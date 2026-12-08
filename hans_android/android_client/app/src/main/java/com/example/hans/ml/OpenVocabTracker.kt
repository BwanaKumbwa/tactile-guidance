package com.example.hans.ml.tracker

import android.graphics.RectF
import android.util.Log
import android.os.SystemClock
import kotlin.math.hypot

class OpenVocabTracker {

    companion object {
        private const val TAG = "OpenVocabTracker"
        const val OCCLUSION_TIMEOUT_MS = 9000L
        private const val HAND_PROXIMITY_THRESHOLD = 0.22f // Normalized distance between hand and target
        const val SYNTHETIC_TARGET_TRACK_ID = 9999
    }

    @Volatile private var activeTargetLabel: String? = null
    private var boundTrackId: Int? = null
    private var lastKnownBox: RectF? = null
    private var lastKnownDepth: Float = -1f
    private var lastSeenTimestamp: Long = 0L
    private var isUnderHandOcclusion: Boolean = false

    @Volatile private var liveTargetDetectedInLastFrame = false

    fun setTarget(label: String, initialBox: RectF? = null, initialDepth: Float = -1f) {
        activeTargetLabel = label
        boundTrackId = null
        lastKnownBox = initialBox
        lastKnownDepth = initialDepth
        lastSeenTimestamp = SystemClock.elapsedRealtime()
        isUnderHandOcclusion = false
        liveTargetDetectedInLastFrame = false
        Log.i(
            TAG,
            "Target tracking set: '$label' at ${initialBox?.let { "[${it.centerX()}, ${it.centerY()}]" } ?: "awaiting detection"}, " +
                "depth=${initialDepth}m"
        )
    }

    fun clearTarget() {
        activeTargetLabel = null
        boundTrackId = null
        lastKnownBox = null
        lastKnownDepth = -1f
        isUnderHandOcclusion = false
        liveTargetDetectedInLastFrame = false
    }

    fun hasActiveTarget(): Boolean = activeTargetLabel != null
    fun currentTargetLabel(): String? = activeTargetLabel
    fun wasTargetDetectedInLastFrame(): Boolean = liveTargetDetectedInLastFrame

    fun activateTarget(label: String) {
        if (activeTargetLabel.equals(label, ignoreCase = true)) {
            lastSeenTimestamp = SystemClock.elapsedRealtime()
            isUnderHandOcclusion = false
            liveTargetDetectedInLastFrame = false
        } else {
            setTarget(label)
        }
    }

    /**
     * Processes live detections with hand-occlusion resilience.
     */
    fun processFrame(
        liveDetections: List<TrackedDetection>,
        currentDepthMapDepthAtCenter: Float = -1f
    ): List<TrackedDetection> {
        liveTargetDetectedInLastFrame = false
        val target = activeTargetLabel ?: return liveDetections
        val now = SystemClock.elapsedRealtime()

        val handDet = liveDetections.firstOrNull { it.classId >= 80 }
        val targetBox = lastKnownBox

        if (targetBox == null) {
            val matchedIndex = liveDetections.indexOfFirst {
                it.classId < 80 && it.label.equals(target, ignoreCase = true)
            }
            if (matchedIndex == -1) return liveDetections

            val matched = liveDetections[matchedIndex]
            boundTrackId = matched.trackId
            lastKnownBox = matched.boundingBox
            lastKnownDepth = matched.depth
            lastSeenTimestamp = now
            liveTargetDetectedInLastFrame = true
            return liveDetections
        }

        // Check if hand is currently near the target's last known location
        val isHandNearby = if (handDet != null && targetBox != null) {
            val dist = hypot(
                handDet.boundingBox.centerX() - targetBox.centerX(),
                handDet.boundingBox.centerY() - targetBox.centerY()
            )
            dist < HAND_PROXIMITY_THRESHOLD
        } else false

        // -------------------------------------------------------------
        // Case 1: Currently bound track ID is visible in live frame
        // -------------------------------------------------------------
        if (boundTrackId != null) {
            val matchedIndex = liveDetections.indexOfFirst { it.trackId == boundTrackId }
            if (matchedIndex != -1) {
                val matched = liveDetections[matchedIndex]
                lastSeenTimestamp = now
                lastKnownBox = matched.boundingBox
                if (matched.depth > 0) lastKnownDepth = matched.depth
                isUnderHandOcclusion = false
                liveTargetDetectedInLastFrame = true

                val aliased = TrackedDetection(
                    trackId = matched.trackId,
                    classId = matched.classId,
                    label = target,
                    confidence = matched.confidence,
                    boundingBox = matched.boundingBox,
                    depth = matched.depth
                )

                val resultList = liveDetections.toMutableList()
                resultList[matchedIndex] = aliased
                return resultList
            }
        }

        // -------------------------------------------------------------
        // Case 2: Track was lost — Check if a candidate re-appeared nearby
        // -------------------------------------------------------------
        if (targetBox != null) {
            val tCenterX = targetBox.centerX()
            val tCenterY = targetBox.centerY()

            val candidateIndex = liveDetections.indexOfFirst { det ->
                det.classId < 80 && hypot(det.boundingBox.centerX() - tCenterX, det.boundingBox.centerY() - tCenterY) < 0.28f
            }

            if (candidateIndex != -1) {
                val candidate = liveDetections[candidateIndex]
                boundTrackId = candidate.trackId
                lastSeenTimestamp = now
                lastKnownBox = candidate.boundingBox
                if (candidate.depth > 0) lastKnownDepth = candidate.depth
                isUnderHandOcclusion = false
                liveTargetDetectedInLastFrame = true

                Log.i(TAG, "✓ Re-associated '$target' to new YOLO track ID ${candidate.trackId}")

                val aliased = TrackedDetection(
                    trackId = candidate.trackId,
                    classId = candidate.classId,
                    label = target,
                    confidence = candidate.confidence,
                    boundingBox = candidate.boundingBox,
                    depth = candidate.depth
                )

                val resultList = liveDetections.toMutableList()
                resultList[candidateIndex] = aliased
                return resultList
            }
        }

        // -------------------------------------------------------------
        // Case 3: Target is occluded (especially by the hand reaching for it)
        // -------------------------------------------------------------
        val timeSinceSeen = now - lastSeenTimestamp

        if (targetBox != null && shouldPersistTarget(timeSinceSeen, isHandNearby)) {
            if (isHandNearby && !isUnderHandOcclusion) {
                isUnderHandOcclusion = true
                Log.d(TAG, "✋ Target '$target' occluded by reaching hand -> holding spatial memory")
            }

            val syntheticDepth = when {
                lastKnownDepth > 0 -> lastKnownDepth
                currentDepthMapDepthAtCenter > 0 -> currentDepthMapDepthAtCenter
                else -> 0.5f
            }

            // Emit persistent synthetic detection so haptic arbitrator keeps guiding the hand to the target
            val persistentTarget = TrackedDetection(
                trackId = SYNTHETIC_TARGET_TRACK_ID,
                classId = 79,
                label = target,
                confidence = 0.85f,
                boundingBox = targetBox,
                depth = syntheticDepth
            )

            return liveDetections + persistentTarget
        }

        return liveDetections
    }

    internal fun shouldPersistTarget(
        timeSinceSeenMs: Long,
        isHandNearby: Boolean = false
    ): Boolean = isHandNearby || timeSinceSeenMs < OCCLUSION_TIMEOUT_MS
}
