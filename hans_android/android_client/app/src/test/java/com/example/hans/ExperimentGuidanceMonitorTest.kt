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
                    "Cup is not currently in the field of view. There is a bottle on the left. " +
                        "Move the camera towards it; the cup may be nearby. " +
                        "I will notify you when the cup is detected.",
                    selection[1].message
                )
                assertEquals("LEFT", selection[1].actualGuidanceSide)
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
    fun conditionTwoUsesHighestConfidenceLiveReferenceAndMidpointIsRight() {
        val monitor = ExperimentGuidanceMonitor()
        val notifications = monitor.selectTarget(
            "cup",
            2,
            listOf(
                obj("apple", confidence = 0.99f, centerX = 0.2f),
                obj("bottle", confidence = 0.85f, centerX = 0.5f)
            )
        )
        assertTrue(notifications[1].message.contains("a bottle on the right"))
        assertEquals("RIGHT", notifications[1].actualGuidanceSide)
    }

    @Test
    fun conditionTwoLiveAppleOnLeftUsesCurrentImageSideAndCorrectArticle() {
        val notifications = ExperimentGuidanceMonitor().selectTarget(
            "banana",
            2,
            listOf(obj("apple", confidence = 0.9f, centerX = 0.2f))
        )

        assertEquals(
            "Banana is not currently in the field of view. There is an apple on the left. " +
                "Move the camera towards it; the banana may be nearby. " +
                "I will notify you when the banana is detected.",
            notifications[1].message
        )
        assertEquals("LEFT", notifications[1].actualGuidanceSide)
    }

    @Test
    fun conditionTwoLiveAppleOnRightUsesCurrentImageSide() {
        val notification = ExperimentGuidanceMonitor().selectTarget(
            "banana",
            2,
            listOf(obj("apple", centerX = 0.8f))
        )[1]

        assertTrue(notification.message.contains("apple on the right"))
        assertEquals("RIGHT", notification.actualGuidanceSide)
    }

    @Test
    fun conditionTwoLiveAppleAtExactMidpointMapsRight() {
        val notification = ExperimentGuidanceMonitor().selectTarget(
            "banana",
            2,
            listOf(obj("apple", centerX = 0.5f))
        )[1]

        assertTrue(notification.message.contains("apple on the right"))
        assertEquals("RIGHT", notification.actualGuidanceSide)
    }

    @Test
    fun conditionTwoLiveAppleOverridesOppositePlannedJsonSide() {
        val plannedJsonGuidanceSide = plannedGuidanceSide("R")
        val notification = ExperimentGuidanceMonitor().selectTarget(
            "banana",
            2,
            listOf(obj("apple", centerX = 0.2f))
        )[1]

        assertEquals("R", plannedJsonGuidanceSide)
        assertTrue(notification.message.contains("apple on the left"))
        assertEquals("LEFT", notification.actualGuidanceSide)
    }

    @Test
    fun conditionTwoFallbackIsSpokenOnceAfterReferenceAppearsAndDisappears() {
        val monitor = ExperimentGuidanceMonitor()
        val initial = monitor.selectTarget("banana", 2, emptyList())
        assertEquals(
            ExperimentGuidanceMonitor.CONDITION_TWO_FALLBACK,
            initial[1].message
        )
        assertEquals(
            "Condition 2 not possible, no similar object detected. Move the camera.",
            initial[1].message
        )
        assertTrue(monitor.update("banana", 2, emptyList(), 100).isEmpty())

        val appleAppears = monitor.update(
            "banana",
            2,
            listOf(obj("apple", centerX = 0.8f)),
            200
        ).single()
        assertTrue(appleAppears.message.contains("apple on the right"))
        assertEquals("RIGHT", appleAppears.actualGuidanceSide)

        assertTrue(monitor.update("banana", 2, emptyList(), 300).isEmpty())
        assertTrue(monitor.update("banana", 2, emptyList(), 400).isEmpty())

        val nextTrial = monitor.resetForTrial(emptyList())
        assertEquals(
            ExperimentGuidanceMonitor.CONDITION_TWO_FALLBACK,
            nextTrial.single { it.type == ExperimentGuidanceMonitor.NotificationType.INITIAL_RECOVERY }
                .message
        )
        assertTrue(monitor.update("banana", 2, emptyList(), 500).isEmpty())
    }

    @Test
    fun conditionTwoSimilarityGuidanceIsSpokenOncePerTrial() {
        val monitor = ExperimentGuidanceMonitor()
        val initial = monitor.selectTarget(
            "banana",
            2,
            listOf(obj("apple", centerX = 0.2f))
        )
        assertTrue(initial[1].message.contains("apple on the left"))

        assertTrue(
            monitor.update(
                "banana",
                2,
                listOf(obj("apple", centerX = 0.8f)),
                100
            ).isEmpty()
        )
        assertEquals(
            ExperimentGuidanceMonitor.CONDITION_TWO_FALLBACK,
            monitor.update("banana", 2, emptyList(), 200).single().message
        )
        assertTrue(
            monitor.update(
                "banana",
                2,
                listOf(obj("apple", centerX = 0.8f)),
                300
            ).isEmpty()
        )

        val nextTrial = monitor.resetForTrial(listOf(obj("apple", centerX = 0.8f)))
        assertTrue(nextTrial.any { it.message.contains("apple on the right") })
    }

    @Test
    fun plannedLeftSideDoesNotInventDirectionWhenNoLiveAppleExists() {
        val plannedJsonGuidanceSide = plannedGuidanceSide("L")
        val notification = ExperimentGuidanceMonitor().selectTarget(
            "banana",
            2,
            emptyList()
        )[1]

        assertEquals("L", plannedJsonGuidanceSide)
        assertEquals(
            ExperimentGuidanceMonitor.CONDITION_TWO_FALLBACK,
            notification.message
        )
        assertEquals(null, notification.actualGuidanceSide)
    }

    @Test
    fun queuedConditionTwoCueIsInvalidatedWithoutRepeatingGuidance() {
        val monitor = ExperimentGuidanceMonitor()
        val leftCue = monitor.selectTarget(
            "banana",
            2,
            listOf(obj("apple", centerX = 0.2f))
        )[1]
        assertTrue(monitor.isNotificationCurrent(leftCue))

        assertTrue(monitor.update(
            "banana",
            2,
            listOf(obj("apple", centerX = 0.8f)),
            100
        ).isEmpty())
        assertFalse(monitor.isNotificationCurrent(leftCue))

        val fallback = monitor.update("banana", 2, emptyList(), 200).single()
        assertEquals(ExperimentGuidanceMonitor.CONDITION_TWO_FALLBACK, fallback.message)
        assertFalse(monitor.isNotificationCurrent(leftCue))
        assertTrue(
            monitor.update(
                "banana",
                2,
                listOf(obj("apple", centerX = 0.8f)),
                300
            ).isEmpty()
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
            "Condition 2 not possible, no similar object detected. Move the camera.",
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

    private fun plannedGuidanceSide(side: String): String? {
        val design = ExperimentDesign.parse(
            """
                {
                  "P3": {
                    "participant_id": 3,
                    "condition_order": [0, 2, 1],
                    "blocks": {
                      "condition_0": [
                        {"trial": 1, "target_object": "banana", "target_position": "B",
                         "similar_object": null, "guidance_side": null}
                      ],
                      "condition_1": [
                        {"trial": 1, "target_object": "banana", "target_position": "L",
                         "similar_object": null, "guidance_side": null}
                      ],
                      "condition_2": [
                        {"trial": 1, "target_object": "banana", "target_position": "R",
                         "similar_object": "apple", "guidance_side": "$side"}
                      ]
                    }
                  }
                }
            """.trimIndent(),
            "3"
        )
        return design.trial(2, 1)?.guidanceSide
    }
}
