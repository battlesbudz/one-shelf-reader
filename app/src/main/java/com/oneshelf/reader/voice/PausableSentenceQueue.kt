package com.oneshelf.reader.voice

import com.oneshelf.reader.core.Sentence

enum class VoicePlaybackState { IDLE, SPEAKING, PAUSED }

/**
 * Speaks one sentence and calls [onDone] when it finishes naturally.
 * [stop] must cut current speech immediately; a late onDone after
 * stop/pause is ignored by the queue.
 */
interface SentenceSpeaker {
    fun speak(text: String, onDone: () -> Unit, onError: () -> Unit = onDone)
    fun stop()
}

/**
 * Sentence-by-sentence read-aloud queue with real pause/resume/stop.
 *
 * Real-use fix (2027-01-01): 1.0 showed Stop only after an engine
 * callback set the speaking sentence, and had no pause at all, so the
 * system-voice path could trap the user in speech they could not stop.
 * Here [state] becomes SPEAKING synchronously in [start], before any
 * engine callback, so Pause/Stop controls render immediately and stay
 * reachable. Pause stops the current sentence and remembers it;
 * resume re-speaks that same sentence; stop ends everything and late
 * callbacks cannot restart speech.
 */
class PausableSentenceQueue(private val speaker: SentenceSpeaker) {
    var state: VoicePlaybackState = VoicePlaybackState.IDLE
        private set
    var currentIndex: Int = -1
        private set

    private var sentences: List<Sentence> = emptyList()
    private var onSentence: (Int) -> Unit = {}
    private var onState: (VoicePlaybackState) -> Unit = {}
    private var generation = 0

    val isActive: Boolean get() = state != VoicePlaybackState.IDLE

    fun start(
        sentences: List<Sentence>,
        startIndex: Int,
        onSentence: (Int) -> Unit,
        onState: (VoicePlaybackState) -> Unit
    ) {
        generation++
        this.sentences = sentences
        this.onSentence = onSentence
        this.onState = onState
        val first = sentences.indexOfFirst { it.index >= startIndex }
        if (first < 0) {
            currentIndex = -1
            setState(VoicePlaybackState.IDLE)
            return
        }
        currentIndex = sentences[first].index
        setState(VoicePlaybackState.SPEAKING)
        speakCurrent()
    }

    fun pause() {
        if (state != VoicePlaybackState.SPEAKING) return
        generation++
        speaker.stop()
        setState(VoicePlaybackState.PAUSED)
    }

    fun resume() {
        if (state != VoicePlaybackState.PAUSED) return
        generation++
        setState(VoicePlaybackState.SPEAKING)
        speakCurrent()
    }

    fun stop() {
        if (state == VoicePlaybackState.IDLE) return
        generation++
        speaker.stop()
        currentIndex = -1
        setState(VoicePlaybackState.IDLE)
    }

    private fun setState(next: VoicePlaybackState) {
        state = next
        onState(next)
    }

    private fun speakCurrent() {
        val sentence = sentences.firstOrNull { it.index == currentIndex }
        if (sentence == null) {
            currentIndex = -1
            setState(VoicePlaybackState.IDLE)
            return
        }
        val gen = generation
        onSentence(sentence.index)
        speaker.speak(sentence.text,
            onDone = {
                if (gen != generation || state != VoicePlaybackState.SPEAKING)
                    return@speak
                val next = sentences.firstOrNull { it.index > currentIndex }
                if (next == null) {
                    currentIndex = -1
                    setState(VoicePlaybackState.IDLE)
                } else {
                    currentIndex = next.index
                    speakCurrent()
                }
            },
            onError = {
                // Engine unavailable/erroring: pause with controls
                // reachable instead of racing through every sentence.
                if (gen == generation && state == VoicePlaybackState.SPEAKING)
                    setState(VoicePlaybackState.PAUSED)
            })
    }
}
