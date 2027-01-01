package com.oneshelf.reader.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.oneshelf.reader.core.Sentence
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class SynthesizedAudio(val samples: FloatArray, val sampleRate: Int)

/** Turns one sentence into audio. The real one wraps sherpa-onnx Piper;
 *  tests use a fake so queue/highlight/speed/stop logic is proven
 *  without native code. */
fun interface SentenceSynthesizer {
    fun synthesize(text: String, speed: Float): SynthesizedAudio
}

/** Plays synthesized samples, blocking until they finish (or stop). */
fun interface AudioSink {
    fun play(samples: FloatArray, sampleRate: Int)
}

/**
 * Sentence queue shared by preview and read-aloud: highlight fires
 * before each sentence is spoken, speed reaches the synthesizer,
 * stop() ends the queue at the next sentence boundary and interrupts
 * the sink via [onStop].
 */
class SentencePlayer(
    private val synthesizer: SentenceSynthesizer,
    private val sink: AudioSink,
    private val onStop: () -> Unit = {}
) {
    private val stopRequested = AtomicBoolean(false)
    @Volatile var isPlaying: Boolean = false
        private set

    fun play(
        sentences: List<Sentence>, startIndex: Int, speed: Float,
        onSentence: (Int) -> Unit, onDone: () -> Unit
    ) {
        stopRequested.set(false)
        isPlaying = true
        try {
            for (sentence in sentences.drop(startIndex.coerceAtLeast(0))) {
                if (stopRequested.get()) break
                onSentence(sentence.index)
                val audio = synthesizer.synthesize(sentence.text, speed)
                if (stopRequested.get()) break
                if (audio.samples.isNotEmpty()) sink.play(audio.samples, audio.sampleRate)
            }
        } finally {
            isPlaying = false
            onDone()
        }
    }

    fun stop() {
        stopRequested.set(true)
        onStop()
    }
}

/**
 * Offline Piper read-aloud via sherpa-onnx. The model pack is
 * downloaded in-app (see PackStore); only the engine native library
 * ships in the APK. Native synthesis cannot run in the build
 * environment, so audible output is device-unproven; everything
 * around it (manifest, checksum, extraction, queue, highlight, speed,
 * fallback) is unit-proven.
 */
class PiperVoiceEngine(private val pack: VoicePack, private val modelDir: File) : VoiceEngine {
    @Volatile var speed: Float = 1f
    private var tts: OfflineTts? = null
    private var track: AudioTrack? = null
    private var worker: Thread? = null
    @Volatile private var sinkActive: Boolean = false

    private fun ensureTts(): OfflineTts {
        tts?.let { return it }
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = File(modelDir, pack.modelFileName).absolutePath,
                    lexicon = "",
                    tokens = File(modelDir, "tokens.txt").absolutePath,
                    dataDir = File(modelDir, "espeak-ng-data").absolutePath
                ),
                numThreads = 2,
                debug = false,
                provider = "cpu"
            )
        )
        return OfflineTts(null, config).also { tts = it }
    }

    private val synthesizer: SentenceSynthesizer = SentenceSynthesizer { text, speed ->
        val audio = ensureTts().generate(text, sid = 0, speed = speed)
        SynthesizedAudio(audio.samples, audio.sampleRate)
    }

    private val sink: AudioSink = AudioSink { samples, sampleRate ->
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer, samples.size * 4))
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track = audioTrack
        try {
            audioTrack.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            audioTrack.play()
            // Wait for playback to finish (or stop() to cut it short).
            val durationMs = samples.size * 1000L / sampleRate
            var waited = 0L
            while (waited < durationMs && sinkActive &&
                audioTrack.playState == AudioTrack.PLAYSTATE_PLAYING
            ) {
                Thread.sleep(50)
                waited += 50
            }
        } finally {
            runCatching { audioTrack.stop() }
            audioTrack.release()
            if (track === audioTrack) track = null
        }
    }

    private val speaker = object : SentenceSpeaker {
        override fun speak(text: String, onDone: () -> Unit, onError: () -> Unit) {
            sinkActive = true
            worker = thread(name = "piper-read-aloud", isDaemon = true) {
                var failed = false
                try {
                    val audio = synthesizer.synthesize(text, speed)
                    if (sinkActive && audio.samples.isNotEmpty())
                        sink.play(audio.samples, audio.sampleRate)
                } catch (_: Throwable) {
                    failed = true
                    // Synthesis failure pauses the queue with controls
                    // reachable instead of racing or trapping.
                    if (sinkActive) onError()
                } finally {
                    if (sinkActive && !failed) onDone()
                }
            }
        }
        override fun stop() {
            sinkActive = false
            runCatching { track?.pause(); track?.flush() }
        }
    }
    private val queue = PausableSentenceQueue(speaker)
    override val state: VoicePlaybackState get() = queue.state

    fun preview(text: String, onState: (VoicePlaybackState) -> Unit = {}) {
        speakSentences(listOf(Sentence(0, text, 0, text.length)), 0, {}, onState)
    }

    override fun speakSentences(
        sentences: List<Sentence>, startIndex: Int,
        onSentence: (Int) -> Unit, onState: (VoicePlaybackState) -> Unit
    ) {
        queue.stop()
        queue.start(sentences, startIndex, onSentence, onState)
    }

    override fun pause() = queue.pause()
    override fun resume() = queue.resume()
    override fun stop() = queue.stop()

    fun shutdown() {
        stop()
        worker?.join(500)
        runCatching { tts?.release() }
        tts = null
    }
}
