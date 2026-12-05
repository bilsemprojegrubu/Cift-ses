package com.bilsem.cift_ses

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlin.math.PI
import kotlin.math.sin

/**
 * Seçilen iki ses çıkışına (ör. iki Bluetooth kulaklık) aynı anda ses çalar.
 * Her çıkış için ayrı bir oynatıcı açılır ve setPreferredDevice ile o cihaza yönlendirilir.
 * Not: İki Bluetooth cihazın aynı anda bağlı kalması telefonun donanımına/Android sürümüne bağlıdır.
 */
class MainActivity : FlutterActivity() {
    private val players = mutableListOf<MediaPlayer>()
    private val tracks = mutableListOf<AudioTrack>()
    private var pendingResult: MethodChannel.Result? = null
    private var pendingIds: IntArray = IntArray(0)

    private companion object {
        const val REQ_PERMS = 100
        const val REQ_CAPTURE = 101
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "cift_ses/audio")
            .setMethodCallHandler { call, result -> handle(call, result) }
    }

    private fun handle(call: MethodCall, result: MethodChannel.Result) {
        try {
            when (call.method) {
                "listOutputs" -> result.success(listOutputs())
                "playFile" -> {
                    val path = call.argument<String>("path")!!
                    val ids = call.argument<List<Int>>("deviceIds")!!
                    playFile(path, ids)
                    result.success(null)
                }
                "playTone" -> {
                    val ids = call.argument<List<Int>>("deviceIds")!!
                    playTone(ids)
                    result.success(null)
                }
                "stop" -> {
                    stopAll()
                    result.success(null)
                }
                "startCapture" -> {
                    pendingIds = call.argument<List<Int>>("deviceIds")!!.toIntArray()
                    pendingResult = result
                    requestPermsThenCapture()
                }
                "captureLevel" -> result.success(CaptureService.level.toDouble())
                "captureLatency" -> result.success(CaptureService.latencyMs)
                "captureStatus" -> result.success(
                    mapOf("active" to CaptureService.active, "error" to CaptureService.lastError)
                )
                "stopCapture" -> {
                    stopService(Intent(this, CaptureService::class.java))
                    result.success(null)
                }
                else -> result.notImplemented()
            }
        } catch (e: Exception) {
            result.error("AUDIO_ERROR", e.message, null)
        }
    }

    private fun requestPermsThenCapture() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) askProjection()
        else ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_PERMS)
    }

    private fun askProjection() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        // Bildirim izni reddedilse de servis çalışır; mikrofon (ses yakalama) şart.
        val micIdx = permissions.indexOf(Manifest.permission.RECORD_AUDIO)
        val micDenied = micIdx >= 0 && grantResults[micIdx] != PackageManager.PERMISSION_GRANTED
        if (micDenied) {
            pendingResult?.error("DENIED", "Ses yakalama için mikrofon izni gerekli", null)
            pendingResult = null
        } else {
            askProjection()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        val res = pendingResult
        pendingResult = null
        if (resultCode == RESULT_OK && data != null) {
            CaptureService.lastError = null
            val svc = Intent(this, CaptureService::class.java)
                .putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(CaptureService.EXTRA_DATA, data)
                .putExtra(CaptureService.EXTRA_DEVICE_IDS, pendingIds)
            ContextCompat.startForegroundService(this, svc)
            res?.success(null)
        } else {
            res?.error("DENIED", "Ses yakalama izni verilmedi", null)
        }
    }

    private fun listOutputs(): List<Map<String, Any>> {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map {
            mapOf(
                "id" to it.id,
                "name" to (it.productName?.toString() ?: "Bilinmeyen"),
                "type" to typeName(it.type)
            )
        }
    }

    private fun typeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Telefon hoparlörü"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Ahize"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Kablolu kulaklık"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth (arama)"
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        else -> "Diğer (tür ${type})"
    }

    private fun deviceById(id: Int): AudioDeviceInfo {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == id }
            ?: throw IllegalStateException("Cihaz bulunamadı (bağlantısı kopmuş olabilir)")
    }

    private fun playFile(path: String, deviceIds: List<Int>) {
        stopAll()
        deviceIds.forEach { id ->
            val device = deviceById(id)
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(path)
            mp.setPreferredDevice(device)
            mp.isLooping = true
            mp.prepare()
            players.add(mp)
        }
        // Hepsi hazırlandıktan sonra arka arkaya başlat (gecikme farkını azaltır).
        players.forEach { it.start() }
    }

    private fun playTone(deviceIds: List<Int>) {
        stopAll()
        val sampleRate = 44100
        val seconds = 2
        val samples = ShortArray(sampleRate * seconds) { i ->
            (sin(2 * PI * 440.0 * i / sampleRate) * Short.MAX_VALUE * 0.3).toInt().toShort()
        }
        deviceIds.forEach { id ->
            val device = deviceById(id)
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
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(samples, 0, samples.size)
            track.setPreferredDevice(device)
            tracks.add(track)
        }
        tracks.forEach { it.play() }
        Thread {
            Thread.sleep(500)
            tracks.forEachIndexed { i, t ->
                android.util.Log.i("CiftSes", "test sesi çıkış ${i + 1}: istenen cihaz=${deviceIds[i]} gerçek yönlendirilen=${t.routedDevice?.id}")
            }
        }.start()
    }

    private fun stopAll() {
        players.forEach {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        players.clear()
        tracks.forEach {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        tracks.clear()
    }

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }
}
