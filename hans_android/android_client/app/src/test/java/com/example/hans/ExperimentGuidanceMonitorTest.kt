package com.example.hans

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentGuidanceMonitorTest {
    @Test
    fun conditionOneUsesOnlyGeneralExplorationCue() {
        val monitor = ExperimentGuidanceMonitor()

        assertEquals(
            "Cup is not currently in the field of view. Move the camera around to look for it. " +
                "I will notify you when it is detected.",
            monitor.handleTargetNotVisible(1, "cup", emptyList())
        )
    }

    @Test
    fun conditionTwoUsesHighestConfidenceRelatedObjectAndDirection() {
        val visible = listOf(
            obj("apple", confidence = 0.99f, centerX = 0.2f),
            obj("bottle", confidence = 0.85f, centerX = 0.8f)
        )

        assertEquals(
            "Cup is not currently in the field of view. There is a bottle on the right. " +
                "Move the camera towards it; the cup may be nearby. " +
                "I will notify you when the cup is detected.",
            ExperimentGuidanceMonitor().handleTargetNotVisible(2, "cup", visible)
        )
    }

    @Test
    fun conditionTwoAssignsHorizontalMidpointToRight() {
        val response = ExperimentGuidanceMonitor().handleTargetNotVisible(
            2,
            "cup",
            listOf(obj("bottle", centerX = 0.5f))
        )

        assertTrue(response.contains("bottle on the right"))
    }

    @Test
    fun targetAndHandNotificationsAreOneShotAndIndependent() {
        val monitor = ExperimentGuidanceMonitor()
        monitor.selectTarget("cup", 1, emptyList())

        val targetVisible = listOf(obj("cup"))
        assertEquals(
            listOf(
                "Cup detected.",
                "Please bring your hand into view to begin guidance."
            ),
            monitor.update("cup", 1, targetVisible)
        )
        assertTrue(monitor.update("cup", 1, targetVisible).isEmpty())

        val handVisible = targetVisible + obj("hand", isHand = true)
        assertTrue(monitor.update("cup", 1, handVisible).isEmpty())
        assertEquals(
            listOf("Please bring your hand into view to begin guidance."),
            monitor.update("cup", 1, targetVisible)
        )
    }

    @Test
    fun conditionTwoCueCanStartWhenRelatedObjectEntersViewLater() {
        val monitor = ExperimentGuidanceMonitor()
        monitor.selectTarget("cup", 2, emptyList())

        assertTrue(monitor.update("cup", 2, emptyList()).isEmpty())
        val cue = monitor.update("cup", 2, listOf(obj("bottle", centerX = 0.1f)))
        assertEquals(1, cue.size)
        assertTrue(cue.single().contains("bottle on the left"))
        assertTrue(monitor.update("cup", 2, listOf(obj("bottle", centerX = 0.1f))).isEmpty())
    }

    @Test
    fun targetIsAnnouncedAgainOnlyAfterItLeavesAndReentersView() {
        val monitor = ExperimentGuidanceMonitor()
        val visible = listOf(obj("cup"), obj("hand", isHand = true))
        monitor.selectTarget("cup", 1, visible)

        assertEquals(
            listOf(
                "Cup is not currently in the field of view. Move the camera around to look for it. " +
                    "I will notify you when it is detected."
            ),
            monitor.update("cup", 1, emptyList())
        )
        assertEquals(listOf("Cup detected."), monitor.update("cup", 1, visible))
        assertTrue(monitor.update("cup", 1, visible).isEmpty())
    }

    @Test
    fun conditionZeroPromptsForHandOnlyWhenTargetIsVisible() {
        val monitor = ExperimentGuidanceMonitor()
        val targetVisible = listOf(obj("cup"))
        monitor.selectTarget("cup", 0, targetVisible)

        assertEquals(
            listOf("Please bring your hand into view to begin guidance."),
            monitor.update("cup", 0, targetVisible)
        )
        assertTrue(monitor.update("cup", 0, targetVisible).isEmpty())

        val handVisible = targetVisible + obj("hand", isHand = true)
        assertTrue(monitor.update("cup", 0, handVisible).isEmpty())
        assertEquals(
            listOf("Please bring your hand into view to begin guidance."),
            monitor.update("cup", 0, targetVisible)
        )
    }

    private fun obj(
        label: String,
        confidence: Float = 0.9f,
        centerX: Float = 0.5f,
        isHand: Boolean = false
    ) = ExperimentGuidanceMonitor.VisibleObject(label, confidence, centerX, isHand)
}
