package com.bilsem.cift_ses

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.os.Process
import android.util.Log
import kotlin.math.sqrt

/**
 * Arka planda çalışır: telefondaki diğer uygulamaların sesini yakalar
 * ve seçilen çıkışlara (kulaklıklara) gerçek zamanlı olarak çalar.
 */
class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private val tracks = mutableListOf<AudioTrack>()
    private val wantedIds = mutableListOf<Int>()
    @Volatile private var running = false
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        // Android, servis başlar başlamaz startForeground çağrılmasını ister.
        startForeground(
            NOTIF_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
        stopCapture()
        try {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
            @Suppress("DEPRECATION")
            val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
                ?: throw IllegalStateException("İzin verisi yok")
            val ids = intent.getIntArrayExtra(EXTRA_DEVICE_IDS) ?: IntArray(0)
            startCapture(resultCode, data, ids)
        } catch (e: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, data: Intent, deviceIds: IntArray) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mpm.getMediaProjection(resultCode, data)
            ?: throw IllegalStateException("Ekran yakalama başlatılamadı")
        // Android 14+ bu geri çağrının kayıtlı olmasını ister.
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, null)
        projection = proj

        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val config = AudioPlaybackCaptureConfiguration.Builder(proj)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .excludeUid(Process.myUid()) // kendi çıkışımızı yakalayıp döngüye girmesin
            .build()
        val minIn = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = AudioRecord.Builder()
            .setAudioFormat(format)
            .setAudioPlaybackCaptureConfig(config)
            .setBufferSizeInBytes(minIn * 2)
            .build()
        record = rec

        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val minOut = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        deviceIds.forEach { id ->
            val device: AudioDeviceInfo = outs.firstOrNull { it.id == id } ?: return@forEach
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minOut * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            track.setPreferredDevice(device)
            tracks.add(track)
            wantedIds.add(id)
        }
        if (tracks.isEmpty()) throw IllegalStateException("Çıkış cihazı bulunamadı")

        val inMs = (minIn * 2) / 4 * 1000 / SAMPLE_RATE
        val outMs = (minOut * 2) / 4 * 1000 / SAMPLE_RATE
        Log.i(TAG, "tampon: yakalama=${inMs}ms, çıkış=${outMs}ms, ek gecikme (en fazla)=${inMs + outMs}ms")

        running = true
        level = 0f
        rec.startRecording()
        tracks.forEach { it.play() }
        worker = Thread {
            val buf = ShortArray(minIn / 2)
            var routedLogged = false
            var lastLog = 0L
            val t0 = System.currentTimeMillis()
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                tracks.forEach { it.write(buf, 0, n) }
                var sum = 0.0
                for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                level = (sqrt(sum / n) / 32768.0).toFloat()
                val now = System.currentTimeMillis()
                if (!routedLogged && now - t0 > 500) {
                    routedLogged = true
                    tracks.forEachIndexed { i, t ->
                        Log.i(TAG, "çıkış ${i + 1}: istenen cihaz=${wantedIds[i]} gerçek yönlendirilen=${t.routedDevice?.id}")
                    }
                }
                if (now - lastLog > 1000) {
                    lastLog = now
                    Log.i(TAG, "yakalanan ses seviyesi=$level tampon-bosalma=${tracks.sumOf { it.underrunCount }}")
                }
            }
        }.also { it.start() }
    }

    private fun stopCapture() {
        running = false
        worker?.join(500)
        worker = null
        try { record?.stop() } catch (_: Exception) {}
        record?.release()
        record = null
        tracks.forEach {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        tracks.clear()
        wantedIds.clear()
        level = 0f
        projection?.stop()
        projection = null
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Çift Ses", NotificationManager.IMPORTANCE_LOW)
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Çift Ses çalışıyor")
            .setContentText("Telefonun sesi seçili kulaklıklara veriliyor")
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    companion object {
        const val TAG = "CiftSes"
        /** Son yakalanan ses bloğunun seviyesi (0.0 - 1.0). Arayüz bunu gösterir. */
        @Volatile var level: Float = 0f
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"
        const val EXTRA_DEVICE_IDS = "deviceIds"
        private const val SAMPLE_RATE = 44100
        private const val NOTIF_ID = 1
        private const val CHANNEL_ID = "cift_ses_capture"
    }
}
