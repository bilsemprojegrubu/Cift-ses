package com.bilsem.cift_ses

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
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
                else -> result.notImplemented()
            }
        } catch (e: Exception) {
            result.error("AUDIO_ERROR", e.message, null)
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
        else -> "Diğer"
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
