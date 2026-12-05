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
import android.media.AudioTimestamp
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
            Log.e(TAG, "başlatılamadı", e)
            lastError = e.message ?: e.toString()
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

        // Ses kısmı ilk denemede açılamazsa (bazen ilk kez açılırken olabiliyor) bir kez daha dene.
        // İzin (projeksiyon) aynı kalır, kullanıcıya tekrar sorulmaz.
        try {
            startAudio(proj, deviceIds)
        } catch (e: Exception) {
            Log.w(TAG, "ses ilk denemede açılamadı, tekrar deneniyor: ${e.message}")
            releaseAudio()
            Thread.sleep(300)
            startAudio(proj, deviceIds)
        }
    }

    private fun startAudio(proj: MediaProjection, deviceIds: IntArray) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        // Telefonun kendi ses hızı (genelde 48000). Aynısını kullanınca dönüşüm (ek gecikme + pil) olmaz.
        val sr = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
        // Ses donanımının bir seferde işlediği parça (burst).
        val burst = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 256
        // Okuma parçası: en az burst, en az ~10 ms. Daha küçüğü işlemciyi boşuna uyandırır.
        val chunkFrames = maxOf(burst, sr / 100)

        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sr)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val config = AudioPlaybackCaptureConfiguration.Builder(proj)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .excludeUid(Process.myUid()) // kendi çıkışımızı yakalayıp döngüye girmesin
            .build()
        val minIn = AudioRecord.getMinBufferSize(
            sr, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        // Bu sadece kapasite; gecikmeyi küçük parçalarla hızlı okumak belirler.
        val rec = AudioRecord.Builder()
            .setAudioFormat(format)
            .setAudioPlaybackCaptureConfig(config)
            .setBufferSizeInBytes(maxOf(minIn * 2, chunkFrames * 4 * 4))
            .build()
        record = rec
        if (rec.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("Ses yakalayıcı açılamadı")

        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val minOut = AudioTrack.getMinBufferSize(
            sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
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
                        .setSampleRate(sr)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                // Kapasite geniş; kullanılan kısım aşağıda küçük başlatılıp gerekirse büyütülür.
                .setBufferSizeInBytes(maxOf(minOut * 2, chunkFrames * 4 * 8))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            track.setPreferredDevice(device)
            // Başlangıç: 3 okuma parçası kadar (baştaki çıtırtıyı önler). Takılırsa ayarlayıcı büyütür.
            track.setBufferSizeInFrames(chunkFrames * 3)
            tracks.add(track)
            wantedIds.add(id)
        }
        if (tracks.isEmpty()) throw IllegalStateException("Çıkış cihazı bulunamadı")

        Log.i(TAG, "ayar: örnek hızı=$sr, burst=$burst, okuma parçası=${chunkFrames * 1000 / sr}ms, " +
            "başlangıç çıkış tamponu=${tracks[0].bufferSizeInFrames * 1000 / sr}ms")

        running = true
        level = 0f
        latencyMs = -1
        rec.startRecording()
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            throw IllegalStateException("Ses yakalama başlamadı")
        }
        active = true
        worker = Thread {
            // Ses iş parçacığı: takılma olmasın diye yüksek öncelik (pil maliyeti yok, sadece sıra önceliği).
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buf = ShortArray(chunkFrames * 2)
            val nTr = tracks.size
            val written = LongArray(nTr)          // her çıkışa kabul edilen toplam kare
            val capOfLast = LongArray(nTr)        // her çıkışa son yazılan karenin yakalamadaki sırası
            val baseUnderrun = IntArray(nTr)
            val lastUnderrun = IntArray(nTr)
            val dropped = LongArray(nTr)
            val maxFrames = IntArray(nTr) { tracks[it].bufferCapacityInFrames }
            // Bekleme alanı: çıkışa o an sığmayan ses atılmaz, en fazla 1 parça bekletilir.
            val pendCap = chunkFrames * 2                      // 1 parça (stereo örnek sayısı)
            val pend = Array(nTr) { ShortArray(pendCap * 2) }
            val pendLen = IntArray(nTr)
            val pendEnd = LongArray(nTr)                       // bekleyen son karenin yakalama sırası
            var readFrames = 0L
            var started = false
            var routedLogged = false
            var lastLog = 0L
            val t0 = System.currentTimeMillis()
            val recTs = AudioTimestamp()
            val trTs = AudioTimestamp()
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                val frames = n / 2
                readFrames += frames
                for (i in 0 until nTr) {
                    val t = tracks[i]
                    val p = pend[i]
                    // 1) Önce bekleyen sesi yaz (beklemeden: diğer kulaklık beklemez).
                    if (pendLen[i] > 0) {
                        val w0 = t.write(p, 0, pendLen[i], AudioTrack.WRITE_NON_BLOCKING)
                        if (w0 > 0) {
                            val startCap = pendEnd[i] - pendLen[i] / 2
                            written[i] += w0 / 2
                            capOfLast[i] = startCap + w0 / 2
                            System.arraycopy(p, w0, p, 0, pendLen[i] - w0)
                            pendLen[i] -= w0
                        }
                    }
                    // 2) Yeni parça: bekleyen yoksa doğrudan yaz, sığmayanı beklemeye al.
                    var off = 0
                    if (pendLen[i] == 0) {
                        val w = t.write(buf, 0, n, AudioTrack.WRITE_NON_BLOCKING)
                        if (w > 0) {
                            written[i] += w / 2
                            capOfLast[i] = readFrames - frames + w / 2
                            off = w
                        }
                    }
                    val rest = n - off
                    if (rest > 0) {
                        System.arraycopy(buf, off, p, pendLen[i], rest)
                        pendLen[i] += rest
                        pendEnd[i] = readFrames
                    }
                    // 3) Bekleme alanı 1 parçayı aşarsa en eski sesi at (gecikme sınırlı kalsın).
                    if (pendLen[i] > pendCap) {
                        val ex = pendLen[i] - pendCap
                        System.arraycopy(p, ex, p, 0, pendCap)
                        pendLen[i] = pendCap
                        dropped[i] += ex / 2
                    }
                }
                if (!started) {
                    // İlk veri yazıldıktan sonra çal: boş tamponla başlayıp sahte takılma sayılmasın.
                    tracks.forEach { it.play() }
                    started = true
                }
                var sum = 0.0
                for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                level = (sqrt(sum / n) / 32768.0).toFloat()

                val now = System.currentTimeMillis()
                if (now - t0 < 500) {
                    for (i in 0 until nTr) { baseUnderrun[i] = tracks[i].underrunCount; lastUnderrun[i] = baseUnderrun[i] }
                    continue
                }
                // Ayarlayıcı: takılma olduysa tamponu bir burst büyüt (üst sınır kapasite).
                for (i in 0 until nTr) {
                    val t = tracks[i]
                    val u = t.underrunCount
                    if (u > lastUnderrun[i]) {
                        lastUnderrun[i] = u
                        val target = minOf(t.bufferSizeInFrames + burst, maxFrames[i])
                        t.setBufferSizeInFrames(target)
                    }
                }
                if (!routedLogged) {
                    routedLogged = true
                    tracks.forEachIndexed { i, t ->
                        Log.i(TAG, "çıkış ${i + 1}: istenen cihaz=${wantedIds[i]} gerçek yönlendirilen=${t.routedDevice?.id}")
                    }
                }
                if (now - lastLog > 1000) {
                    lastLog = now
                    // Gerçek gecikme: sesin yakalandığı an ile hoparlöre/kulaklığa çıktığı an arası.
                    var worst = -1
                    val parts = StringBuilder()
                    if (rec.getTimestamp(recTs, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                        val nowNs = System.nanoTime()
                        // Yakalama tarafı: son okuduğumuz ses ne kadar önce yakalanmış (kuyruk yaşı).
                        val capSide = ((nowNs - (recTs.nanoTime + (readFrames - recTs.framePosition) * 1_000_000_000L / sr)) / 1_000_000L).toInt()
                        parts.append(" yakalama-tarafi=${capSide}ms")
                        for (i in 0 until nTr) {
                            if (!tracks[i].getTimestamp(trTs)) continue
                            val present = trTs.nanoTime + (written[i] - trTs.framePosition) * 1_000_000_000L / sr
                            val captured = recTs.nanoTime + (capOfLast[i] - recTs.framePosition) * 1_000_000_000L / sr
                            val ms = ((present - captured) / 1_000_000L).toInt()
                            val outSide = ((present - nowNs) / 1_000_000L).toInt()
                            if (ms > worst) worst = ms
                            parts.append(" çıkış${i + 1}=${ms}ms (cikis-tarafi=${outSide}ms)")
                        }
                    }
                    latencyMs = worst
                    val tb = tracks.joinToString(",") { "${it.bufferSizeInFrames * 1000 / sr}ms" }
                    val un = (0 until nTr).sumOf { tracks[it].underrunCount - baseUnderrun[it] }
                    Log.i(TAG, "yakalanan ses seviyesi=$level gecikme-olcum=$worst" +
                        " |$parts | çıkış tamponu=$tb tampon-bosalma=$un atılan-kare=${dropped.sum()}")
                }
            }
        }.also { it.start() }
    }

    private fun stopCapture() {
        releaseAudio()
        projection?.stop()
        projection = null
    }

    private fun releaseAudio() {
        active = false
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
        latencyMs = -1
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
        /** Ölçülen gerçek ek gecikme (ms); -1 = henüz ölçülemedi. */
        @Volatile var latencyMs: Int = -1
        /** Yakalama şu an gerçekten çalışıyor mu. */
        @Volatile var active: Boolean = false
        /** Son başlatma hatası (ekranda gösterilir); null = hata yok. */
        @Volatile var lastError: String? = null
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"
        const val EXTRA_DEVICE_IDS = "deviceIds"
        private const val NOTIF_ID = 1
        private const val CHANNEL_ID = "cift_ses_capture"
    }
}
