package com.example.hans

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentGuidanceMonitorTest {
    @Test
    fun conditionZeroOrdersSelectionDetectionAndHandPrompt() {
        val monitor = ExperimentGuidanceMonitor()
        val notifications = monitor.selectTarget("cup", 0, listOf(obj("cup")))

        assertEquals(
            listOf(
                ExperimentGuidanceMonitor.NotificationType.TARGET_CONFIRMATION,
                ExperimentGuidanceMonitor.NotificationType.TARGET_DETECTED,
                ExperimentGuidanceMonitor.NotificationType.HAND_PROMPT
            ),
            notifications.map { it.type }
        )
        assertEquals("Target set to cup.", notifications[0].message)
        assertEquals("Cup detected.", notifications[1].message)
        assertEquals(ExperimentGuidanceMonitor.HAND_PROMPT, notifications[2].message)
    }

    @Test
    fun recoveryConditionsAnnounceSelectionThenInitialCueThenFirstDetection() {
        for (condition in 1..2) {
            val monitor = ExperimentGuidanceMonitor()
            val selection = monitor.selectTarget("cup", condition, listOf(obj("bottle", centerX = 0.2f)))

            assertEquals(
                listOf(
                    ExperimentGuidanceMonitor.NotificationType.TARGET_CONFIRMATION,
                    ExperimentGuidanceMonitor.NotificationType.INITIAL_RECOVERY
                ),
                selection.map { it.type }
            )
            if (condition == 1) {
                assertEquals(
                    "Cup is not currently in the field of view. Move the camera around to look for it. " +
                        "I will notify you when it is detected.",
                    selection[1].message
                )
            } else {
                assertEquals(
                    "Cup not in view. There is a bottle on the left. " +
                        "The cup may be nearby. Move the camera that way.",
                    selection[1].message
                )
            }

            val firstDetection = monitor.update("cup", condition, listOf(obj("cup")), 1_000)
            assertEquals(
                listOf(
                    ExperimentGuidanceMonitor.NotificationType.TARGET_DETECTED,
                    ExperimentGuidanceMonitor.NotificationType.HAND_PROMPT
                ),
                firstDetection.map { it.type }
            )
            assertTrue(monitor.update("cup", condition, emptyList(), 1_100).isEmpty())
            assertTrue(monitor.update("cup", condition, listOf(obj("cup")), 1_200).isEmpty())
        }
    }

    @Test
    fun conditionTwoKeepsHighestConfidenceSimilarityAndMidpointOnRight() {
        val monitor = ExperimentGuidanceMonitor()
        val notifications = monitor.selectTarget(
            "cup",
            2,
            listOf(
                obj("apple", confidence = 0.99f, centerX = 0.2f),
                obj("bottle", confidence = 0.85f, centerX = 0.5f)
            )
        )
        assertTrue(notifications[1].message.contains("bottle on the right"))
    }

    @Test
    fun conditionTwoUsesAnBeforeVowelReferenceNames() {
        val notifications = ExperimentGuidanceMonitor().selectTarget(
            "banana",
            2,
            listOf(obj("apple", confidence = 0.9f, centerX = 0.2f))
        )

        assertEquals(
            "Banana not in view. There is an apple on the left. " +
                "The banana may be nearby. Move the camera that way.",
            notifications[1].message
        )
    }

    @Test
    fun conditionTwoKeepsExistingNoSimilarObjectMessage() {
        val notifications = ExperimentGuidanceMonitor().selectTarget(
            "cup",
            2,
            emptyList()
        )
        assertEquals(
            "Condition 2 not possible, no semantically similar object in view",
            notifications[1].message
        )
    }

    @Test
    fun notificationStateDoesNotRepeatAcrossTargetOrHandFluctuations() {
        val monitor = ExperimentGuidanceMonitor()
        monitor.selectTarget("cup", 0, emptyList())
        val firstDetection = monitor.update("cup", 0, listOf(obj("cup")), 100)
        assertEquals(
            listOf(
                ExperimentGuidanceMonitor.NotificationType.TARGET_DETECTED,
                ExperimentGuidanceMonitor.NotificationType.HAND_PROMPT
            ),
            firstDetection.map { it.type }
        )

        assertTrue(monitor.update("cup", 0, listOf(obj("cup"), obj("hand", isHand = true)), 200).isEmpty())
        assertTrue(monitor.update("cup", 0, listOf(obj("cup")), 300).isEmpty())
        assertTrue(monitor.update("cup", 0, emptyList(), 400).isEmpty())
        assertTrue(monitor.update("cup", 0, listOf(obj("cup")), 500).isEmpty())
    }

    @Test
    fun temporaryTargetLossDoesNotAnnounceAndReacquisitionIsSilent() {
        val monitor = ExperimentGuidanceMonitor()
        monitor.selectTarget("cup", 0, listOf(obj("cup"), obj("hand", isHand = true)))

        assertTrue(monitor.update("cup", 0, emptyList(), 1_000).isEmpty())
        assertTrue(monitor.update("cup", 0, emptyList(), 3_999).isEmpty())
        assertTrue(
            monitor.update("cup", 0, listOf(obj("cup"), obj("hand", isHand = true)), 4_000)
                .isEmpty()
        )
        assertTrue(monitor.update("cup", 0, emptyList(), 5_000).isEmpty())
    }

    @Test
    fun sustainedLossAnnouncesAtThreeSecondsOnceAndReacquisitionCancelsPendingEvent() {
        val monitor = ExperimentGuidanceMonitor()
        monitor.selectTarget("cup", 1, listOf(obj("cup"), obj("hand", isHand = true)))

        assertTrue(monitor.update("cup", 1, emptyList(), 10_000).isEmpty())
        assertTrue(monitor.update("cup", 1, emptyList(), 12_999).isEmpty())
        val loss = monitor.update("cup", 1, emptyList(), 13_000).single()
        assertEquals(ExperimentGuidanceMonitor.NotificationType.TARGET_LOST, loss.type)
        assertEquals(
            "The cup is no longer in view. Move the camera around to locate it again.",
            loss.message
        )
        assertTrue(monitor.isNotificationCurrent(loss))
        assertTrue(monitor.update("cup", 1, emptyList(), 16_000).isEmpty())

        assertTrue(monitor.update("cup", 1, listOf(obj("cup"), obj("hand", isHand = true)), 16_100).isEmpty())
        assertFalse(monitor.isNotificationCurrent(loss))
        assertTrue(monitor.update("cup", 1, emptyList(), 17_000).isEmpty())
        val nextEpisode = monitor.update("cup", 1, emptyList(), 20_000).single()
        assertEquals(ExperimentGuidanceMonitor.NotificationType.TARGET_LOST, nextEpisode.type)
    }

    @Test
    fun newTargetAndTrialRestartTheIndependentNotificationStates() {
        val monitor = ExperimentGuidanceMonitor()
        monitor.selectTarget("cup", 1, listOf(obj("cup")))
        assertTrue(monitor.update("cup", 1, listOf(obj("cup")), 1).isEmpty())

        val newTarget = monitor.selectTarget("bottle", 1, listOf(obj("bottle")))
        assertEquals("Target set to bottle.", newTarget.first().message)
        assertEquals(
            listOf(
                ExperimentGuidanceMonitor.NotificationType.TARGET_CONFIRMATION,
                ExperimentGuidanceMonitor.NotificationType.TARGET_DETECTED,
                ExperimentGuidanceMonitor.NotificationType.HAND_PROMPT
            ),
            newTarget.map { it.type }
        )

        val newTrial = monitor.resetForTrial(listOf(obj("bottle"), obj("hand", isHand = true)))
        assertEquals("Target set to bottle.", newTrial.first().message)
        assertEquals(
            listOf(
                ExperimentGuidanceMonitor.NotificationType.TARGET_CONFIRMATION,
                ExperimentGuidanceMonitor.NotificationType.TARGET_DETECTED
            ),
            newTrial.map { it.type }
        )
    }

    @Test
    fun targetSelectedWhileVisibleDoesNotRepeatConfirmationOrDetection() {
        val monitor = ExperimentGuidanceMonitor()
        val selected = monitor.selectTarget("cup", 0, listOf(obj("cup"), obj("hand", isHand = true)))
        assertEquals(
            listOf(
                ExperimentGuidanceMonitor.NotificationType.TARGET_CONFIRMATION,
                ExperimentGuidanceMonitor.NotificationType.TARGET_DETECTED
            ),
            selected.map { it.type }
        )
        assertTrue(monitor.update("cup", 0, listOf(obj("cup"), obj("hand", isHand = true)), 10).isEmpty())
    }

    private fun obj(
        label: String,
        confidence: Float = 0.9f,
        centerX: Float = 0.5f,
        isHand: Boolean = false
    ) = ExperimentGuidanceMonitor.VisibleObject(label, confidence, centerX, isHand)
}
