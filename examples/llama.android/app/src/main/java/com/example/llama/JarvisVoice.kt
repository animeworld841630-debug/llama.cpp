package com.example.llama

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.io.FileOutputStream

object JarvisVoice {
    private const val FOLDER = "vits-piper-en_GB-alan-medium"

    private var tts: OfflineTts? = null
    private var track: AudioTrack? = null
    private var worker: Thread? = null
    @Volatile private var cancelled = false
    private val main = Handler(Looper.getMainLooper())

    private fun copyAssets(context: Context, path: String, target: File) {
        val list = context.assets.list(path) ?: emptyArray()
        if (list.isEmpty()) {
            if (!target.exists()) {
                target.parentFile?.mkdirs()
                context.assets.open(path).use { input ->
                    FileOutputStream(target).use { input.copyTo(it) }
                }
            }
        } else {
            target.mkdirs()
            for (name in list) {
                copyAssets(context, path + "/" + name, File(target, name))
            }
        }
    }

    private fun load(context: Context): OfflineTts {
        tts?.let { return it }
        val base = File(context.filesDir, "voice")
        copyAssets(context, FOLDER, File(base, FOLDER))
        val dir = File(base, FOLDER)
        val vits = OfflineTtsVitsModelConfig(
            model = File(dir, "en_GB-alan-medium.onnx").absolutePath,
            tokens = File(dir, "tokens.txt").absolutePath,
            dataDir = File(dir, "espeak-ng-data").absolutePath
        )
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(vits = vits, numThreads = 2, debug = false)
        )
        val engine = OfflineTts(config = config)
        tts = engine
        return engine
    }

    fun speak(context: Context, text: String, talking: (Boolean) -> Unit) {
        stop()
        if (text.isBlank()) { talking(false); return }
        cancelled = false
        val app = context.applicationContext
        worker = Thread {
            try {
                val engine = load(app)
                val audio = engine.generate(text = text.take(600), sid = 0, speed = 1.0f)
                if (cancelled) return@Thread
                val samples = audio.samples
                val rate = audio.sampleRate
                val bytes = samples.size * 2
                val newTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bytes)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                val pcm = ShortArray(samples.size) { i ->
                    (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                newTrack.write(pcm, 0, pcm.size)
                track = newTrack
                main.post { talking(true) }
                newTrack.play()
                val ms = samples.size * 1000L / rate
                var waited = 0L
                while (waited < ms + 200 && !cancelled) {
                    Thread.sleep(50)
                    waited += 50
                }
                newTrack.release()
            } catch (e: Throwable) {
                android.util.Log.e("JarvisVoice", "Voice failed", e)
            } finally {
                main.post { talking(false) }
            }
        }.also { it.start() }
    }

    fun stop() {
        cancelled = true
        try { track?.stop() } catch (e: Exception) { }
        track = null
    }
}
