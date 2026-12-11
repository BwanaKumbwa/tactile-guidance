package com.example.hans

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class PlannedExperimentTrial(
    val condition: Int,
    val conditionTrialNumber: Int,
    val targetObject: String,
    val targetPosition: String,
    val similarObject: String?,
    val guidanceSide: String?
)

data class ParticipantExperimentDesign(
    val participantId: String,
    val conditionOrder: List<Int>,
    val trialsByCondition: Map<Int, List<PlannedExperimentTrial>>
) {
    fun trial(condition: Int, conditionTrialNumber: Int): PlannedExperimentTrial? =
        trialsByCondition[condition]
            ?.firstOrNull { it.conditionTrialNumber == conditionTrialNumber }

    fun trialsInSessionOrder(): List<PlannedExperimentTrial> =
        conditionOrder.flatMap { condition -> trialsByCondition[condition].orEmpty() }
}

data class TrialProgress(
    val condition: Int,
    val conditionTrialNumber: Int,
    val outcome: String
)

object ExperimentDesign {
    const val ASSET_FILE = "experiment_design.json"

    @Throws(IOException::class, IllegalArgumentException::class)
    fun load(context: Context, participantId: String): ParticipantExperimentDesign {
        val json = context.assets.open(ASSET_FILE).bufferedReader(Charsets.UTF_8).use { it.readText() }
        return parse(json, participantId)
    }

    fun parse(json: String, participantId: String): ParticipantExperimentDesign {
        val normalizedParticipantId = normalizeParticipantId(participantId)
        val root = JSONObject(json)
        val key = "P$normalizedParticipantId"
        require(root.has(key)) {
            "Participant $normalizedParticipantId is not included in $ASSET_FILE."
        }

        val participant = root.getJSONObject(key)
        require(participant.getInt("participant_id").toString() == normalizedParticipantId) {
            "Participant ID does not match design entry $key."
        }

        val conditionOrder = participant.getJSONArray("condition_order").toIntList()
        require(conditionOrder.size == 3 && conditionOrder.toSet() == setOf(0, 1, 2)) {
            "Participant $normalizedParticipantId must have one ordered block for each condition."
        }

        val blocks = participant.getJSONObject("blocks")
        val trialsByCondition = (0..2).associateWith { condition ->
            val rows = blocks.getJSONArray("condition_$condition")
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val trialNumber = row.getInt("trial")
                require(trialNumber == index + 1) {
                    "Condition $condition trial order is invalid for participant $normalizedParticipantId."
                }

                val target = row.getString("target_object")
                require(target.equals("banana", ignoreCase = true)) {
                    "Participant $normalizedParticipantId has an unsupported target in condition $condition."
                }
                val position = row.getString("target_position")
                require(position in TARGET_POSITIONS) {
                    "Participant $normalizedParticipantId has an invalid target position."
                }
                val similarObject = row.nullableString("similar_object")
                val guidanceSide = row.nullableString("guidance_side")
                if (condition == 2) {
                    require(
                        !similarObject.isNullOrBlank() &&
                            guidanceSide != null &&
                            guidanceSide in GUIDANCE_SIDES
                    ) {
                        "Participant $normalizedParticipantId has incomplete Condition 2 guidance."
                    }
                } else {
                    require(similarObject == null && guidanceSide == null) {
                        "Participant $normalizedParticipantId has unexpected reference guidance."
                    }
                }

                PlannedExperimentTrial(
                    condition = condition,
                    conditionTrialNumber = trialNumber,
                    targetObject = target,
                    targetPosition = position,
                    similarObject = similarObject,
                    guidanceSide = guidanceSide
                )
            }
        }

        require(trialsByCondition.values.all { it.isNotEmpty() }) {
            "Participant $normalizedParticipantId must have planned trials in every condition."
        }

        return ParticipantExperimentDesign(
            participantId = normalizedParticipantId,
            conditionOrder = conditionOrder,
            trialsByCondition = trialsByCondition
        )
    }

    fun normalizeParticipantId(value: String): String {
        val digits = value.trim().uppercase().removePrefix("P")
        require(digits.isNotEmpty() && digits.all { it.isDigit() }) {
            "Enter a participant ID from experiment_design.json."
        }
        return digits.toIntOrNull()?.toString()
            ?: throw IllegalArgumentException("Invalid participant ID.")
    }

    fun nextTrial(
        design: ParticipantExperimentDesign,
        records: List<TrialProgress>
    ): PlannedExperimentTrial? {
        for (plannedTrial in design.trialsInSessionOrder()) {
            val recorded = records.firstOrNull {
                it.condition == plannedTrial.condition &&
                    it.conditionTrialNumber == plannedTrial.conditionTrialNumber
            }
            if (recorded == null) return plannedTrial
            if (recorded.outcome.isBlank()) return null
        }
        return null
    }

    private fun JSONArray.toIntList(): List<Int> =
        List(length()) { index -> getInt(index) }

    private fun JSONObject.nullableString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    private val TARGET_POSITIONS = setOf("L", "R", "B")
    private val GUIDANCE_SIDES = setOf("L", "R")
}
