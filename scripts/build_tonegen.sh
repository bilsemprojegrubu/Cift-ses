#!/usr/bin/env bash
# Test için ayrı bir "ses üreten" uygulama derler (sürekli 440 Hz çalar).
# Çift Ses uygulamasının başka bir uygulamanın sesini yakaladığını kanıtlamak için kullanılır.
set -euo pipefail
OUT=/tmp/tonegen
rm -rf "$OUT"
flutter create --platforms android --org test.tone --project-name tonegen "$OUT" >/dev/null
KT=$(find "$OUT/android/app/src/main/kotlin" -name MainActivity.kt)
cat > "$KT" <<'KOT'
package test.tone.tonegen

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import io.flutter.embedding.android.FlutterActivity
import kotlin.math.PI
import kotlin.math.sin

class MainActivity : FlutterActivity() {
    companion object { @Volatile var started = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (started) return
        started = true
        Thread {
            val sr = 44100
            val min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val t = AudioTrack.Builder()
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
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(min * 2)
                .build()
            t.play()
            val buf = ShortArray(2048)
            var ph = 0.0
            while (true) {
                for (i in buf.indices) {
                    buf[i] = (sin(ph) * 12000).toInt().toShort()
                    ph += 2 * PI * 440 / sr
                }
                t.write(buf, 0, buf.size)
            }
        }.start()
    }
}
KOT
(cd "$OUT" && flutter build apk --debug)
ls -l "$OUT/build/app/outputs/flutter-apk/app-debug.apk"
