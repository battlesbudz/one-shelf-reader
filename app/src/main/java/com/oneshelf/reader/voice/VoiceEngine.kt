package com.oneshelf.reader.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.oneshelf.reader.core.Sentence
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

interface VoiceEngine {
    /** State becomes SPEAKING synchronously, before any engine
     *  callback, so Pause/Stop controls are reachable immediately. */
    fun speakSentences(
        sentences: List<Sentence>, startIndex: Int,
        onSentence: (Int) -> Unit, onState: (VoicePlaybackState) -> Unit
    )
    fun pause()
    fun resume()
    fun stop()
    val state: VoicePlaybackState
    val isSpeaking: Boolean get() = state == VoicePlaybackState.SPEAKING
}

data class VoicePack(
    val id: String, val name: String, val detail: String,
    val sizeLabel: String, val url: String, val fileName: String,
    /** "female" / "male" / "" */
    val gender: String = "",
    /** "piper" packs can speak read-aloud; others are stored only. */
    val engine: String = "piper",
    /** Exact download size and SHA-256 from the publisher's release. */
    val sizeBytes: Long = 0,
    val sha256: String = "",
    /** Folder inside the archive and the model file inside it. */
    val modelDirName: String = "",
    val modelFileName: String = ""
)

// Sizes and SHA-256 values are the publisher's release digests
// (k2-fsa/sherpa-onnx, tts-models release). The female pack was
// re-downloaded and re-hashed 2026-12-31 and matched exactly.
val VOICE_PACKS = listOf(
    VoicePack(
        "piper-lessac", "Piper — Lessac (female)", "Clear US female voice",
        "67 MB",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-lessac-medium.tar.bz2",
        "vits-piper-en_US-lessac-medium.tar.bz2",
        gender = "female", engine = "piper",
        sizeBytes = 67_230_653L,
        sha256 = "9e3febfacf0abf4270172d2958bcec246032b7e88efc2720840cc80c93de334e",
        modelDirName = "vits-piper-en_US-lessac-medium",
        modelFileName = "en_US-lessac-medium.onnx"
    ),
    VoicePack(
        "piper-ryan", "Piper — Ryan (male)", "Clear US male voice",
        "67 MB",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-ryan-medium.tar.bz2",
        "vits-piper-en_US-ryan-medium.tar.bz2",
        gender = "male", engine = "piper",
        sizeBytes = 67_213_100L,
        sha256 = "c546af78b6395b4e7c4ce1ed899438b64426a362f5d4ec5fecd090ded9ad7505",
        modelDirName = "vits-piper-en_US-ryan-medium",
        modelFileName = "en_US-ryan-medium.onnx"
    ),
    VoicePack(
        "kokoro", "Kokoro — natural voices", "Most natural, several voices in one pack",
        "320 MB",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-en-v0_19.tar.bz2",
        "kokoro-en-v0_19.tar.bz2",
        gender = "", engine = "kokoro",
        sizeBytes = 319_625_534L,
        sha256 = "912804855a04745fa77a30be545b3f9a5d15c4d66db00b88cbcd4921df605ac7",
        modelDirName = "kokoro-en-v0_19",
        modelFileName = "model.onnx"
    )
)

fun classifyVoice(name: String): String {
    val n = name.lowercase()
    val femaleHints = listOf("female", "woman", "zira", "samantha", "karen", "moira",
        "fiona", "veena", "aria", "jenny", "emma", "lessac", "kristin", "amy", "salli")
    val maleHints = listOf("male", "man", "david", "daniel", "alex", "fred", "ryan",
        "matthew", "justin", "joey", "brian", "russell")
    return when {
        femaleHints.any { it in n } -> "female"
        maleHints.any { it in n } -> "male"
        else -> "unknown"
    }
}

class SystemTtsEngine(context: Context) : VoiceEngine {
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private var pending: (() -> Unit)? = null
    private var utteranceDone: (() -> Unit)? = null
    private var utteranceError: (() -> Unit)? = null

    private val speaker = object : SentenceSpeaker {
        override fun speak(text: String, onDone: () -> Unit, onError: () -> Unit) {
            val run: () -> Unit = {
                utteranceDone = onDone
                utteranceError = onError
                val result = tts?.speak(
                    text, TextToSpeech.QUEUE_FLUSH, null, "oneshelf-sentence")
                if (result == TextToSpeech.ERROR) {
                    utteranceDone = null
                    utteranceError = null
                    onError()
                }
            }
            if (ready) run() else pending = run
        }
        override fun stop() {
            pending = null
            utteranceDone = null
            utteranceError = null
            tts?.stop()
        }
    }
    private val queue = PausableSentenceQueue(speaker)
    override val state: VoicePlaybackState get() = queue.state

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                tts?.language = Locale.US
                tts?.setOnUtteranceProgressListener(
                    object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            val done = utteranceDone
                            utteranceDone = null
                            done?.invoke()
                        }
                        @Deprecated("deprecated")
                        override fun onError(utteranceId: String?) {
                            val error = utteranceError
                            utteranceDone = null
                            utteranceError = null
                            error?.invoke()
                        }
                    })
                pending?.invoke(); pending = null
            } else {
                val error = utteranceError
                pending = null
                utteranceDone = null
                utteranceError = null
                error?.invoke()
            }
        }
    }

    fun availableVoices(): List<Pair<String, String>> =
        tts?.voices?.map { it.name to classifyVoice(it.name) } ?: emptyList()

    fun selectGender(gender: String): Boolean {
        val engine = tts ?: return false
        val voice = engine.voices?.firstOrNull { classifyVoice(it.name) == gender }
            ?: return false
        engine.voice = voice
        return true
    }

    fun setSpeed(speed: Float) {
        tts?.setSpeechRate(speed.coerceIn(0.5f, 2.5f))
    }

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
        tts?.shutdown()
        tts = null
    }
}

/** Real pack download with progress; returns bytes written. */
fun downloadVoicePack(pack: VoicePack, destDir: File, onProgress: (Float) -> Unit): Long {
    destDir.mkdirs()
    val dest = File(destDir, pack.fileName)
    val tmp = File(destDir, pack.fileName + ".part")
    var connection = URL(pack.url).openConnection() as HttpURLConnection
    connection.instanceFollowRedirects = true
    connection.connectTimeout = 30_000
    connection.readTimeout = 60_000
    // Follow redirects manually across hosts if needed.
    var redirects = 0
    while (connection.responseCode in 301..308 && redirects < 5) {
        val next = connection.getHeaderField("Location") ?: break
        connection.disconnect()
        connection = URL(next).openConnection() as HttpURLConnection
        connection.connectTimeout = 30_000
        connection.readTimeout = 60_000
        redirects++
    }
    val total = connection.contentLengthLong
    var written = 0L
    connection.inputStream.use { input ->
        tmp.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                written += read
                if (total > 0) onProgress(written.toFloat() / total)
            }
        }
    }
    if (dest.exists()) dest.delete()
    tmp.renameTo(dest)
    onProgress(1f)
    return written
}

/**
 * Download a voice pack, verify its SHA-256 against the manifest, and
 * extract it ready to speak. A checksum mismatch deletes the download
 * and throws a plain message; nothing half-installed is left behind.
 * Returns the installed model directory.
 */
fun installVoicePack(pack: VoicePack, voicesDir: File, onProgress: (Float) -> Unit): File {
    downloadVoicePack(pack, voicesDir, onProgress)
    val archive = File(voicesDir, pack.fileName)
    if (!verifyPackFile(pack, archive)) {
        archive.delete()
        error("That download did not match its checksum, so it was deleted " +
            "instead of installed. Check your connection and download it again.")
    }
    val installed = extractVoicePack(pack, archive, voicesDir)
    archive.delete()
    return installed
}
