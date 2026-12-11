package com.example.hans

import java.util.Locale

class ExperimentGuidanceMonitor {
    data class VisibleObject(
        val label: String,
        val confidence: Float,
        val centerX: Float,
        val isHand: Boolean = false
    )

    enum class NotificationType {
        TARGET_CONFIRMATION,
        INITIAL_RECOVERY,
        TARGET_DETECTED,
        HAND_PROMPT,
        TARGET_LOST
    }

    data class Notification(
        val type: NotificationType,
        val message: String,
        val lossEpisode: Long = -1
    )

    private var target = ""
    private var condition = -1
    private var targetConfirmationSent = false
    private var initialRecoverySent = false
    private var targetEverDetected = false
    private var handPromptSent = false
    private var lossStartedAtMs: Long? = null
    private var lossAnnounced = false
    private var lossEpisode = 0L

    @Synchronized
    fun selectTarget(
        selectedTarget: String,
        selectedCondition: Int,
        visibleObjects: List<VisibleObject>,
        plannedSimilarObject: String? = null,
        plannedGuidanceSide: String? = null
    ): List<Notification> {
        target = selectedTarget
        condition = selectedCondition
        targetConfirmationSent = false
        initialRecoverySent = false
        targetEverDetected = false
        handPromptSent = false
        lossStartedAtMs = null
        lossAnnounced = false
        lossEpisode++
        val targetVisible = isTargetVisible(visibleObjects)
        val notifications = mutableListOf<Notification>()
        if (!targetConfirmationSent) {
            targetConfirmationSent = true
            notifications += Notification(
                NotificationType.TARGET_CONFIRMATION,
                "Target set to $selectedTarget."
            )
        }
        if (
            selectedCondition in RECOVERY_CONDITIONS &&
            !targetVisible &&
            !initialRecoverySent
        ) {
            initialRecoverySent = true
            notifications += Notification(
                NotificationType.INITIAL_RECOVERY,
                handleTargetNotVisible(
                    selectedCondition,
                    selectedTarget,
                    visibleObjects,
                    plannedSimilarObject,
                    plannedGuidanceSide
                )
            )
        }
        if (targetVisible) {
            targetEverDetected = true
            notifications += targetDetectedNotification()
            appendHandPromptIfNeeded(notifications, visibleObjects)
        }
        return notifications
    }

    @Synchronized
    fun update(
        activeTarget: String,
        activeCondition: Int,
        visibleObjects: List<VisibleObject>,
        elapsedRealtimeMs: Long
    ): List<Notification> {
        if (
            activeCondition !in EXPERIMENT_CONDITIONS ||
            activeTarget.isBlank() ||
            activeTarget.equals("none", ignoreCase = true)
        ) {
            clear()
            return emptyList()
        }

        if (target != activeTarget || condition != activeCondition) {
            target = activeTarget
            condition = activeCondition
            targetConfirmationSent = false
            initialRecoverySent = false
            targetEverDetected = false
            handPromptSent = false
            lossStartedAtMs = null
            lossAnnounced = false
            lossEpisode++
            return emptyList()
        }

        val targetVisible = isTargetVisible(visibleObjects)
        val notifications = mutableListOf<Notification>()
        if (targetVisible) {
            lossStartedAtMs = null
            lossAnnounced = false
            if (!targetEverDetected) {
                targetEverDetected = true
                notifications += targetDetectedNotification()
            }
            appendHandPromptIfNeeded(notifications, visibleObjects)
            return notifications
        }

        if (targetEverDetected) {
            if (lossStartedAtMs == null) {
                lossStartedAtMs = elapsedRealtimeMs
                lossAnnounced = false
                lossEpisode++
            } else if (
                !lossAnnounced &&
                elapsedRealtimeMs - lossStartedAtMs!! >= TARGET_LOSS_ANNOUNCEMENT_DELAY_MS
            ) {
                lossAnnounced = true
                notifications += Notification(
                    NotificationType.TARGET_LOST,
                    "The $target is no longer in view. Move the camera around to locate it again.",
                    lossEpisode
                )
            }
            return notifications
        }

        return notifications
    }

    @Synchronized
    fun update(
        activeTarget: String,
        activeCondition: Int,
        visibleObjects: List<VisibleObject>
    ): List<String> = update(
        activeTarget,
        activeCondition,
        visibleObjects,
        android.os.SystemClock.elapsedRealtime()
    ).map { it.message }

    @Synchronized
    fun isNotificationCurrent(notification: Notification): Boolean =
        notification.type != NotificationType.TARGET_LOST ||
            (target.isNotBlank() &&
                lossStartedAtMs != null &&
                lossEpisode == notification.lossEpisode)

    @Synchronized
    fun currentTarget(): String = target

    @Synchronized
    fun resetForTrial(visibleObjects: List<VisibleObject>): List<Notification> {
        if (target.isBlank() || condition !in EXPERIMENT_CONDITIONS) return emptyList()
        return selectTarget(target, condition, visibleObjects)
    }

    fun handleTargetNotVisible(
        selectedCondition: Int,
        selectedTarget: String,
        visibleObjects: List<VisibleObject>,
        plannedSimilarObject: String? = null,
        plannedGuidanceSide: String? = null
    ): String {
        val displayTarget = selectedTarget.replaceFirstChar { it.uppercase(Locale.ROOT) }
        if (isTargetVisible(selectedTarget, visibleObjects)) {
            return "$displayTarget detected."
        }

        return when (selectedCondition) {
            1 -> "$displayTarget is not currently in the field of view. " +
                "Move the camera around to look for it. I will notify you when it is detected."
            2 -> {
                val referenceLabel = plannedSimilarObject
                    ?: findReferenceObject(selectedTarget, visibleObjects)?.label
                    ?: return "Condition 2 not possible, no semantically similar object in view"
                val direction = when (plannedGuidanceSide) {
                    "L" -> "left"
                    "R" -> "right"
                    else -> findReferenceObject(selectedTarget, visibleObjects)
                        ?.let { if (it.centerX < 0.5f) "left" else "right" }
                        ?: return "Condition 2 not possible, no semantically similar object in view"
                }
                "$displayTarget not in view. There is a $referenceLabel on the $direction. " +
                    "The ${selectedTarget.lowercase(Locale.ROOT)} may be nearby. Move the camera that way."
            }
            else -> ""
        }
    }

    private fun appendHandPromptIfNeeded(
        notifications: MutableList<Notification>,
        visibleObjects: List<VisibleObject>
    ) {
        if (!handPromptSent && visibleObjects.none { it.isHand }) {
            handPromptSent = true
            notifications += Notification(NotificationType.HAND_PROMPT, HAND_PROMPT)
        }
    }

    private fun targetDetectedNotification() = Notification(
        NotificationType.TARGET_DETECTED,
        "${target.replaceFirstChar { it.uppercase(Locale.ROOT) }} detected."
    )

    private fun isTargetVisible(objects: List<VisibleObject>): Boolean =
        isTargetVisible(target, objects)

    private fun isTargetVisible(selectedTarget: String, objects: List<VisibleObject>): Boolean =
        objects.any { !it.isHand && it.label.equals(selectedTarget, ignoreCase = true) }

    private fun findReferenceObject(objects: List<VisibleObject>): VisibleObject? =
        findReferenceObject(target, objects)

    private fun findReferenceObject(
        selectedTarget: String,
        objects: List<VisibleObject>
    ): VisibleObject? {
        val normalizedTarget = selectedTarget.lowercase(Locale.ROOT)
        val category = CATEGORIES.entries.firstOrNull { normalizedTarget in it.value }?.key ?: return null
        return objects
            .asSequence()
            .filter { !it.isHand && !it.label.equals(selectedTarget, ignoreCase = true) }
            .filter { it.label.lowercase(Locale.ROOT) in CATEGORIES.getValue(category) }
            .maxByOrNull { it.confidence }
    }

    private fun clear() {
        target = ""
        condition = -1
        targetConfirmationSent = false
        initialRecoverySent = false
        targetEverDetected = false
        handPromptSent = false
        lossStartedAtMs = null
        lossAnnounced = false
        lossEpisode++
    }

    companion object {
        const val HAND_PROMPT = "Please bring your hand into view to begin guidance."
        const val TARGET_LOSS_ANNOUNCEMENT_DELAY_MS = 3_000L
        private val EXPERIMENT_CONDITIONS = setOf(0, 1, 2)
        private val RECOVERY_CONDITIONS = setOf(1, 2)

        private val CATEGORIES = mapOf(
            "food" to setOf(
                "banana", "apple", "orange", "broccoli", "carrot", "sandwich",
                "hot dog", "pizza", "donut", "cake"
            ),
            "furniture" to setOf("chair", "couch", "bed", "dining table"),
            "decoration" to setOf("potted plant", "book", "clock", "vase", "teddy bear"),
            "dishes" to setOf("bottle", "wine glass", "cup", "fork", "knife", "spoon", "bowl")
        )
    }
}
