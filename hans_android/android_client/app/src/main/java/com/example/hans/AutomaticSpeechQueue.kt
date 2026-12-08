package com.example.hans

import java.util.ArrayDeque

class AutomaticSpeechQueue(
    private val startSpeech: (text: String, utteranceId: String) -> Boolean
) {
    data class Speech(
        val text: String,
        val tag: String? = null,
        val isValid: () -> Boolean = { true }
    )

    private data class QueuedSpeech(
        val text: String,
        val tag: String?,
        val isValid: () -> Boolean,
        val utteranceId: String,
        var hasStarted: Boolean = false
    )

    private val pending = ArrayDeque<QueuedSpeech>()
    private var active: QueuedSpeech? = null
    private var nextId = 0L

    @Synchronized
    fun enqueue(speech: Speech, priority: Boolean = false) {
        enqueueAll(listOf(speech), priority)
    }

    @Synchronized
    fun enqueueAll(speeches: List<Speech>, priority: Boolean = false) {
        if (priority) {
            speeches.asReversed().forEach { pending.addFirst(it.toQueuedSpeech()) }
        } else {
            speeches.forEach { pending.addLast(it.toQueuedSpeech()) }
        }
        startNext()
    }

    @Synchronized
    fun cancelPending(tag: String) {
        pending.removeAll { it.tag == tag }
    }

    @Synchronized
    fun cancel(tag: String, stopUnstartedSpeech: (String) -> Unit) {
        cancelPending(tag)
        val current = active
        if (current?.tag == tag && !current.hasStarted) {
            active = null
            stopUnstartedSpeech(current.utteranceId)
            startNext()
        }
    }

    @Synchronized
    fun onSpeechStarted(utteranceId: String?): String? {
        if (utteranceId != null && active?.utteranceId == utteranceId) {
            active?.hasStarted = true
            return active?.text
        }
        return null
    }

    @Synchronized
    fun onSpeechFinished(utteranceId: String?) {
        if (utteranceId == null || active?.utteranceId != utteranceId) return
        active = null
        startNext()
    }

    @Synchronized
    fun interrupt(): Boolean {
        val hadSpeech = active != null || pending.isNotEmpty()
        active = null
        pending.clear()
        return hadSpeech
    }

    private fun startNext() {
        while (active == null && pending.isNotEmpty()) {
            val next = pending.removeFirst()
            if (!next.isValid()) continue
            active = next
            if (startSpeech(next.text, next.utteranceId)) return
            active = null
        }
    }

    private fun Speech.toQueuedSpeech() = QueuedSpeech(
        text = text,
        tag = tag,
        isValid = isValid,
        utteranceId = "automatic-${nextId++}"
    )
}
