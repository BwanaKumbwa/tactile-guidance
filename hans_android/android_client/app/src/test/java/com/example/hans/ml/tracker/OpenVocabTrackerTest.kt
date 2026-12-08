package com.example.hans.ml.tracker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenVocabTrackerTest {
    @Test
    fun persistsForNineSecondsAndKeepsIndefiniteHandNearbyExtension() {
        val tracker = OpenVocabTracker()

        assertTrue(tracker.shouldPersistTarget(8_999L))
        assertFalse(tracker.shouldPersistTarget(9_000L))
        assertTrue(tracker.shouldPersistTarget(90_000L, isHandNearby = true))
    }
}
