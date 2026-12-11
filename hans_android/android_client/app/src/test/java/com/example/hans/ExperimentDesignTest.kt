package com.example.hans

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExperimentDesignTest {
    @Test
    fun parsesParticipantOrderAndPredefinedTrialMetadata() {
        val design = ExperimentDesign.parse(designJson, "P3")

        assertEquals("3", design.participantId)
        assertEquals(listOf(0, 2, 1), design.conditionOrder)
        assertEquals("banana", design.trial(0, 1)?.targetObject)
        assertEquals("B", design.trial(0, 1)?.targetPosition)
        assertEquals("apple", design.trial(2, 1)?.similarObject)
        assertEquals("R", design.trial(2, 1)?.guidanceSide)
    }

    @Test
    fun allCompletedOutcomesAdvanceByDesignOrder() {
        val design = ExperimentDesign.parse(designJson, "3")
        val first = TrialProgress(0, 1, "technical_failure")
        val next = design.trial(0, 2)

        assertEquals(
            next,
            ExperimentDesign.nextTrial(design, listOf(first))
        )
        assertEquals(
            design.trial(2, 1),
            ExperimentDesign.nextTrial(
                design,
                listOf(first, TrialProgress(0, 2, "participant_failure"))
            )
        )
        assertEquals(
            design.trial(2, 1),
            ExperimentDesign.nextTrial(
                design,
                listOf(first, TrialProgress(0, 2, "success"))
            )
        )
    }

    @Test
    fun doesNotAdvancePastAnActiveTrialAndCompletesAllPlannedTrials() {
        val design = ExperimentDesign.parse(designJson, "3")
        val activeRecord = TrialProgress(0, 1, "")

        assertNull(ExperimentDesign.nextTrial(design, listOf(activeRecord)))
        assertEquals(
            design.trial(1, 1),
            ExperimentDesign.nextTrial(
                design,
                listOf(
                    TrialProgress(0, 1, "success"),
                    TrialProgress(0, 2, "success"),
                    TrialProgress(2, 1, "success")
                )
            )
        )
        assertNull(
            ExperimentDesign.nextTrial(
                design,
                listOf(
                    TrialProgress(0, 1, "success"),
                    TrialProgress(0, 2, "success"),
                    TrialProgress(2, 1, "success"),
                    TrialProgress(1, 1, "success")
                )
            )
        )
    }

    private val designJson = """
        {
          "P3": {
            "participant_id": 3,
            "condition_order": [0, 2, 1],
            "blocks": {
              "condition_0": [
                {"trial": 1, "target_object": "banana", "target_position": "B",
                 "similar_object": null, "guidance_side": null},
                {"trial": 2, "target_object": "banana", "target_position": "L",
                 "similar_object": null, "guidance_side": null}
              ],
              "condition_1": [
                {"trial": 1, "target_object": "banana", "target_position": "R",
                 "similar_object": null, "guidance_side": null}
              ],
              "condition_2": [
                {"trial": 1, "target_object": "banana", "target_position": "L",
                 "similar_object": "apple", "guidance_side": "R"}
              ]
            }
          }
        }
    """.trimIndent()
}
