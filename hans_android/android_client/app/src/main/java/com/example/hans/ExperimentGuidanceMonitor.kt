package com.example.hans

import java.util.Locale

class ExperimentGuidanceMonitor {
    data class VisibleObject(
        val label: String,
        val confidence: Float,
        val centerX: Float,
        val isHand: Boolean = false
    )

    private var target = ""
    private var condition = -1
    private var targetWasVisible = false
    private var handPromptSent = false
    private var lastReferenceObject: String? = null

    @Synchronized
    fun selectTarget(
        selectedTarget: String,
        selectedCondition: Int,
        visibleObjects: List<VisibleObject>
    ) {
        target = selectedTarget
        condition = selectedCondition
        val targetVisible = isTargetVisible(visibleObjects)
        targetWasVisible = targetVisible
        handPromptSent = selectedCondition in RECOVERY_CONDITIONS &&
            targetVisible && visibleObjects.none { it.isHand }
        lastReferenceObject = if (!targetVisible && condition == 2) {
            findReferenceObject(visibleObjects)?.label
        } else {
            null
        }
    }

    @Synchronized
    fun update(
        activeTarget: String,
        activeCondition: Int,
        visibleObjects: List<VisibleObject>
    ): List<String> {
        if (visibleObjects.any { it.isHand }) {
            handPromptSent = false
        }
        if (activeCondition !in EXPERIMENT_CONDITIONS || activeTarget.isBlank() || activeTarget == "none") {
            target = ""
            targetWasVisible = false
            handPromptSent = false
            lastReferenceObject = null
            return emptyList()
        }

        if (target != activeTarget || condition != activeCondition) {
            selectTarget(activeTarget, activeCondition, visibleObjects)
            return emptyList()
        }

        val targetVisible = isTargetVisible(visibleObjects)
        if (!targetVisible) {
            val wasVisible = targetWasVisible
            targetWasVisible = false
            handPromptSent = false

            if (condition == 0) {
                return emptyList()
            }
            if (condition == 1 && wasVisible) {
                return listOf(handleTargetNotVisible(condition, target, visibleObjects))
            }
            if (condition == 2) {
                val reference = findReferenceObject(visibleObjects)
                val referenceName = reference?.label
                val referenceChanged = referenceName != null && referenceName != lastReferenceObject
                lastReferenceObject = referenceName
                if (referenceChanged) {
                    return listOf(handleTargetNotVisible(condition, target, visibleObjects))
                }
                if (wasVisible && reference == null) {
                    return listOf(handleTargetNotVisible(condition, target, visibleObjects))
                }
            }
            return emptyList()
        }

        val messages = mutableListOf<String>()
        if (!targetWasVisible && condition in RECOVERY_CONDITIONS) {
            messages += "${target.replaceFirstChar { it.uppercase(Locale.ROOT) }} detected."
        }
        targetWasVisible = true
        lastReferenceObject = null
        if (visibleObjects.none { it.isHand } && !handPromptSent) {
            messages += HAND_PROMPT
            handPromptSent = true
        }
        return messages
    }

    fun handleTargetNotVisible(
        selectedCondition: Int,
        selectedTarget: String,
        visibleObjects: List<VisibleObject>
    ): String {
        val displayTarget = selectedTarget.replaceFirstChar { it.uppercase(Locale.ROOT) }
        if (isTargetVisible(selectedTarget, visibleObjects)) {
            val detected = "$displayTarget detected."
            return if (visibleObjects.none { it.isHand }) "$detected $HAND_PROMPT" else detected
        }

        return when (selectedCondition) {
            1 -> "$displayTarget is not currently in the field of view. " +
                "Move the camera around to look for it. I will notify you when it is detected."
            2 -> {
                val reference = findReferenceObject(selectedTarget, visibleObjects)
                    ?: return "Condition 2 not possible, no semantically similar object in view"
                val direction = when {
                    reference.centerX < 0.5f -> "left"
                    else -> "right"
                }
                val startsWithVowel = reference.label.firstOrNull()
                    ?.lowercaseChar()
                    ?.let { it in "aeiou" } == true
                val article = if (startsWithVowel) "an" else "a"
                "$displayTarget is not currently in the field of view. There is $article " +
                    "${reference.label} on the $direction. Move the camera towards it; " +
                    "the $selectedTarget may be nearby. I will notify you when the " +
                    "$selectedTarget is detected."
            }
            else -> ""
        }
    }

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

    companion object {
        private const val HAND_PROMPT = "Please bring your hand into view to begin guidance."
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
