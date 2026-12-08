package com.example.hans

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticSpeechQueueTest {
    @Test
    fun immediateSelectionQueuePrecedesLaterAsynchronousTargetResponse() {
        val started = mutableListOf<Pair<String, String>>()
        val queue = AutomaticSpeechQueue { text, id ->
            started += text to id
            true
        }
        val monitor = ExperimentGuidanceMonitor()

        queue.enqueueAll(
            monitor.selectTarget("cup", 1, emptyList()).map {
                AutomaticSpeechQueue.Speech(it.message)
            },
            priority = true
        )
        queue.enqueueAll(
            monitor.update("cup", 1, listOf(
                ExperimentGuidanceMonitor.VisibleObject("cup", 0.9f, 0.5f)
            ), 1_000).map {
                AutomaticSpeechQueue.Speech(it.message)
            }
        )

        assertEquals("Target set to cup.", started.single().first)
        queue.onSpeechFinished(started.last().second)
        assertEquals(
            "Cup is not currently in the field of view. Move the camera around to look for it. " +
                "I will notify you when it is detected.",
            started.last().first
        )
        queue.onSpeechFinished(started.last().second)
        assertEquals("Cup detected.", started.last().first)
    }

    @Test
    fun groupedTargetAnnouncementFinishesBeforePromptAndOtherNotifications() {
        val started = mutableListOf<Pair<String, String>>()
        val queue = AutomaticSpeechQueue { text, id ->
            started += text to id
            true
        }

        queue.enqueueAll(
            listOf(
                AutomaticSpeechQueue.Speech("Cup detected."),
                AutomaticSpeechQueue.Speech(
                    ExperimentGuidanceMonitor.HAND_PROMPT,
                    tag = HAND_PROMPT_TAG
                )
            ),
            priority = true
        )
        queue.enqueue(AutomaticSpeechQueue.Speech("Another automatic notification."))

        assertEquals(listOf("Cup detected."), started.map { it.first })
        queue.onSpeechFinished(started[0].second)
        assertEquals(
            listOf("Cup detected.", ExperimentGuidanceMonitor.HAND_PROMPT),
            started.map { it.first }
        )
        queue.onSpeechFinished(started[1].second)
        assertEquals(
            listOf(
                "Cup detected.",
                ExperimentGuidanceMonitor.HAND_PROMPT,
                "Another automatic notification."
            ),
            started.map { it.first }
        )
    }

    @Test
    fun obsoleteQueuedHandPromptCanBeCancelled() {
        val started = mutableListOf<Pair<String, String>>()
        val queue = AutomaticSpeechQueue { text, id ->
            started += text to id
            true
        }

        queue.enqueueAll(
            listOf(
                AutomaticSpeechQueue.Speech("Bottle detected."),
                AutomaticSpeechQueue.Speech(
                    ExperimentGuidanceMonitor.HAND_PROMPT,
                    tag = HAND_PROMPT_TAG
                )
            )
        )
        queue.cancelPending(HAND_PROMPT_TAG)
        queue.onSpeechFinished(started.single().second)

        assertEquals(listOf("Bottle detected."), started.map { it.first })
    }

    @Test
    fun handPromptIsSkippedIfHandBecomesVisibleBeforePlayback() {
        val started = mutableListOf<Pair<String, String>>()
        val queue = AutomaticSpeechQueue { text, id ->
            started += text to id
            true
        }
        var handVisible = false

        queue.enqueueAll(
            listOf(
                AutomaticSpeechQueue.Speech("Cup detected."),
                AutomaticSpeechQueue.Speech(
                    ExperimentGuidanceMonitor.HAND_PROMPT,
                    tag = HAND_PROMPT_TAG,
                    isValid = { !handVisible }
                )
            )
        )
        handVisible = true
        queue.onSpeechFinished(started.single().second)

        assertEquals(listOf("Cup detected."), started.map { it.first })
    }

    @Test
    fun unstartedHandPromptCanBeStoppedWithoutCuttingTheTargetAnnouncement() {
        val started = mutableListOf<Pair<String, String>>()
        val stopped = mutableListOf<String>()
        val queue = AutomaticSpeechQueue { text, id ->
            started += text to id
            true
        }
        queue.enqueueAll(
            listOf(
                AutomaticSpeechQueue.Speech("Bottle detected."),
                AutomaticSpeechQueue.Speech(
                    ExperimentGuidanceMonitor.HAND_PROMPT,
                    tag = HAND_PROMPT_TAG
                )
            )
        )
        queue.enqueue(AutomaticSpeechQueue.Speech("Other notification."))

        queue.onSpeechFinished(started.single().second)
        val unstartedPromptId = started.last().second
        queue.cancel(HAND_PROMPT_TAG) { stopped += it }

        assertEquals(unstartedPromptId, stopped.single())
        assertEquals(
            listOf(
                "Bottle detected.",
                ExperimentGuidanceMonitor.HAND_PROMPT,
                "Other notification."
            ),
            started.map { it.first }
        )
    }

    @Test
    fun deliberateInterruptionClearsCurrentAndQueuedSpeech() {
        val started = mutableListOf<Pair<String, String>>()
        val queue = AutomaticSpeechQueue { text, id ->
            started += text to id
            true
        }
        queue.enqueue(AutomaticSpeechQueue.Speech("Current announcement."))
        queue.enqueue(AutomaticSpeechQueue.Speech("Queued announcement."))
        val interruptedUtterance = started.single().second

        assertTrue(queue.interrupt())
        queue.onSpeechFinished(interruptedUtterance)

        assertEquals(listOf("Current announcement."), started.map { it.first })
        assertFalse(queue.interrupt())
    }

    @Test
    fun targetLossNotificationIsDiscardedAfterReacquisition() {
        val started = mutableListOf<Pair<String, String>>()
        val queue = AutomaticSpeechQueue { text, id ->
            started += text to id
            true
        }
        var targetVisible = false
        queue.enqueue(AutomaticSpeechQueue.Speech("Current announcement."))
        queue.enqueue(
            AutomaticSpeechQueue.Speech(
                "The cup is no longer in view. Move the camera around to locate it again.",
                tag = TARGET_LOSS_TAG,
                isValid = { !targetVisible }
            )
        )

        targetVisible = true
        queue.onSpeechFinished(started.single().second)
        assertEquals(listOf("Current announcement."), started.map { it.first })
    }

    companion object {
        private const val HAND_PROMPT_TAG = "experiment-hand-prompt"
        private const val TARGET_LOSS_TAG = "experiment-target-loss"
    }
}
