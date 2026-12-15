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
        val lossEpisode: Long = -1,
        val actualGuidanceSide: String? = null
    )

    private data class ConditionTwoCue(
        val side: String,
        val message: String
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
    private var lastConditionTwoCue: ConditionTwoCue? = null
    private var conditionTwoFallbackSent = false
    private var conditionTwoSimilarityGuidanceSent = false
    private var conditionTwoReferenceMissingSinceMs: Long? = null

    @Synchronized
    fun selectTarget(
        selectedTarget: String,
        selectedCondition: Int,
        visibleObjects: List<VisibleObject>,
        elapsedRealtimeMs: Long = 0L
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
        lastConditionTwoCue = null
        conditionTwoFallbackSent = false
        conditionTwoSimilarityGuidanceSent = false
        conditionTwoReferenceMissingSinceMs = null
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
            val recovery = recoveryNotification(
                selectedCondition,
                selectedTarget,
                visibleObjects,
                elapsedRealtimeMs
            )
            if (recovery != null) notifications += recovery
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
            lastConditionTwoCue = null
            conditionTwoFallbackSent = false
            conditionTwoSimilarityGuidanceSent = false
            conditionTwoReferenceMissingSinceMs = null
            lossEpisode++
            return emptyList()
        }

        val targetVisible = isTargetVisible(visibleObjects)
        val notifications = mutableListOf<Notification>()
        if (targetVisible) {
            lossStartedAtMs = null
            lossAnnounced = false
            lastConditionTwoCue = null
            conditionTwoReferenceMissingSinceMs = null
            if (!targetEverDetected) {
                targetEverDetected = true
                notifications += targetDetectedNotification()
            }
            appendHandPromptIfNeeded(notifications, visibleObjects)
            return notifications
        }

        if (condition == 2) {
            val cue = conditionTwoCue(target, visibleObjects)
            if (cue != null) {
                conditionTwoReferenceMissingSinceMs = null
                val cueChanged = cue != lastConditionTwoCue
                lastConditionTwoCue = cue
                if (cueChanged && !conditionTwoSimilarityGuidanceSent) {
                    conditionTwoSimilarityGuidanceSent = true
                    notifications += Notification(
                        NotificationType.INITIAL_RECOVERY,
                        cue.message,
                        actualGuidanceSide = cue.side
                    )
                }
            } else {
                lastConditionTwoCue = null
                if (!conditionTwoFallbackSent && !conditionTwoSimilarityGuidanceSent) {
                    val missingSince = conditionTwoReferenceMissingSinceMs
                        ?: elapsedRealtimeMs.also {
                            conditionTwoReferenceMissingSinceMs = it
                        }
                    if (elapsedRealtimeMs - missingSince >= CONDITION_TWO_FALLBACK_DELAY_MS) {
                        conditionTwoFallbackSent = true
                        notifications += Notification(
                            NotificationType.INITIAL_RECOVERY,
                            CONDITION_TWO_FALLBACK
                        )
                    }
                }
            }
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
        when {
            notification.type == NotificationType.TARGET_LOST ->
                target.isNotBlank() &&
                    lossStartedAtMs != null &&
                    lossEpisode == notification.lossEpisode
            notification.actualGuidanceSide != null ->
                lastConditionTwoCue?.side == notification.actualGuidanceSide &&
                    lastConditionTwoCue?.message == notification.message
            else -> true
        }

    @Synchronized
    fun currentTarget(): String = target

    @Synchronized
    fun resetForTrial(
        visibleObjects: List<VisibleObject>,
        elapsedRealtimeMs: Long = 0L
    ): List<Notification> {
        if (target.isBlank() || condition !in EXPERIMENT_CONDITIONS) return emptyList()
        return selectTarget(target, condition, visibleObjects, elapsedRealtimeMs)
    }

    fun handleTargetNotVisible(
        selectedCondition: Int,
        selectedTarget: String,
        visibleObjects: List<VisibleObject>
    ): String {
        val displayTarget = selectedTarget.replaceFirstChar { it.uppercase(Locale.ROOT) }
        if (isTargetVisible(selectedTarget, visibleObjects)) {
            return "$displayTarget detected."
        }

        return when (selectedCondition) {
            1 -> "$displayTarget is not currently in the field of view. " +
                "Move the camera around to look for it. I will notify you when it is detected."
            2 -> conditionTwoCue(selectedTarget, visibleObjects)?.message
                ?: CONDITION_TWO_FALLBACK
            else -> ""
        }
    }

    private fun recoveryNotification(
        selectedCondition: Int,
        selectedTarget: String,
        visibleObjects: List<VisibleObject>,
        elapsedRealtimeMs: Long
    ): Notification? {
        if (selectedCondition == 2) {
            val cue = conditionTwoCue(selectedTarget, visibleObjects)
            lastConditionTwoCue = cue
            if (cue == null) {
                conditionTwoReferenceMissingSinceMs = elapsedRealtimeMs
                return null
            } else {
                conditionTwoSimilarityGuidanceSent = true
            }
            return Notification(
                NotificationType.INITIAL_RECOVERY,
                cue.message,
                actualGuidanceSide = cue.side
            )
        }
        return Notification(
            NotificationType.INITIAL_RECOVERY,
            handleTargetNotVisible(selectedCondition, selectedTarget, visibleObjects)
        )
    }

    private fun conditionTwoCue(
        selectedTarget: String,
        visibleObjects: List<VisibleObject>
    ): ConditionTwoCue? {
        val reference = findReferenceObject(selectedTarget, visibleObjects) ?: return null
        val side = if (reference.centerX < 0.5f) "LEFT" else "RIGHT"
        val direction = side.lowercase(Locale.ROOT)
        val article = if (
            reference.label.firstOrNull()?.lowercaseChar()?.let { it in "aeiou" } == true
        ) {
            "an"
        } else {
            "a"
        }
        val displayTarget = selectedTarget.replaceFirstChar { it.uppercase(Locale.ROOT) }
        return ConditionTwoCue(
            side = side,
            message = "$displayTarget is not currently in the field of view. " +
                "There is $article ${reference.label} on the $direction. " +
                "Move the camera towards it; the ${selectedTarget.lowercase(Locale.ROOT)} " +
                "may be nearby. I will notify you when the " +
                "${selectedTarget.lowercase(Locale.ROOT)} is detected."
        )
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
        lastConditionTwoCue = null
        conditionTwoFallbackSent = false
        conditionTwoSimilarityGuidanceSent = false
        conditionTwoReferenceMissingSinceMs = null
        lossEpisode++
    }

    companion object {
        const val HAND_PROMPT = "Please bring your hand into view to begin guidance."
        const val TARGET_LOSS_ANNOUNCEMENT_DELAY_MS = 3_000L
        const val CONDITION_TWO_FALLBACK_DELAY_MS = 3_000L
        const val CONDITION_TWO_FALLBACK =
            "Condition 2 not possible, no similar object detected. Move the camera."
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
