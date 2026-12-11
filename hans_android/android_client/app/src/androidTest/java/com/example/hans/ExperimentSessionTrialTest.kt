package com.example.hans

import android.content.Context
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.hans.ai.LocalHansBrain
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperimentSessionTrialTest {
    @Test
    fun appAndTargetRestorationDoNotStartTrialsButNewBananaRequestDoes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "2"
        val sessionPreferences =
            context.getSharedPreferences("experiment_session", Context.MODE_PRIVATE)
        val sessionKeys = listOf("mode", "participant_id", "condition")
        val previousSessionValues = snapshot(sessionPreferences, sessionKeys)
        val trialPreferences =
            context.getSharedPreferences("experiment_trial_logs", Context.MODE_PRIVATE)
        val trialKeys = participantTrialKeys(participantId)
        val previousTrialValues = snapshot(trialPreferences, trialKeys)
        val files = participantFiles(context, participantId)
        val previousFiles = files.associateWith { file ->
            if (file.exists()) file.readBytes() else null
        }

        try {
            clearState(sessionPreferences, sessionKeys)
            clearState(trialPreferences, trialKeys)
            files.forEach(File::delete)

            ExperimentSession.startExperiment(context, participantId)
            val logger = ExperimentTrialLogger.forCurrentSession(context)!!
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertNull(logger.activeTrialTarget())

            var targetSelectionCallbacks = 0
            val brain = LocalHansBrain(
                context = context,
                apiUrl = "",
                apiKey = "",
                model = "",
                hardwareStatusProvider = { false to false },
                onTargetSelected = { target, _, _, eventTimestampMs ->
                    targetSelectionCallbacks++
                    logger.acceptTarget(target, eventTimestampMs)
                }
            )
            brain.restoreTargetForActiveExperimentTrial("banana")
            assertEquals("banana", brain.activeTarget)
            assertEquals(0, targetSelectionCallbacks)
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))

            val recreatedLogger = ExperimentTrialLogger.forCurrentSession(context)!!
            recreatedLogger.printParticipantStartupSummary()
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertNull(recreatedLogger.activeTrialTarget())

            assertFalse(recreatedLogger.acceptTarget("apple", 1_700_000_100_000L).accepted)
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            val accepted = recreatedLogger.acceptTarget("banana", 1_700_000_101_000L)
            assertTrue(accepted.accepted)
            assertEquals(0, accepted.trial?.condition)
            assertEquals(1, accepted.trial?.conditionTrialNumber)
            assertTrue(ExperimentTrialLogger.hasActiveTrial(context, participantId))
        } finally {
            restore(sessionPreferences, sessionKeys, previousSessionValues)
            restore(trialPreferences, trialKeys, previousTrialValues)
            previousFiles.forEach { (file, contents) ->
                if (contents == null) {
                    file.delete()
                } else {
                    file.parentFile?.mkdirs()
                    file.writeBytes(contents)
                }
            }
        }
    }

    @Test
    fun pendingNoteTokenSurvivesQueriesProgressionAndLoggerRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "5"
        val sessionPreferences =
            context.getSharedPreferences("experiment_session", Context.MODE_PRIVATE)
        val sessionKeys = listOf("mode", "participant_id", "condition")
        val previousSessionValues = snapshot(sessionPreferences, sessionKeys)
        val trialPreferences =
            context.getSharedPreferences("experiment_trial_logs", Context.MODE_PRIVATE)
        val trialKeys = participantTrialKeys(participantId)
        val previousTrialValues = snapshot(trialPreferences, trialKeys)
        val files = participantFiles(context, participantId)
        val previousFiles = files.associateWith { file ->
            if (file.exists()) file.readBytes() else null
        }

        try {
            clearState(sessionPreferences, sessionKeys)
            clearState(trialPreferences, trialKeys)
            files.forEach(File::delete)
            ExperimentSession.startExperiment(context, participantId)
            var logger = ExperimentTrialLogger.forCurrentSession(context)!!
            var timestamp = 1_700_000_500_000L

            fun startAndEnd(command: String, automatic: Boolean = false): String {
                val accepted = logger.acceptTarget("banana", timestamp)
                assertTrue(accepted.accepted)
                val trial = accepted.trial!!
                timestamp += 1_000L
                val ended = if (automatic) {
                    logger.handleCommand(
                        command,
                        targetObject = "banana",
                        eventTimestampMs = timestamp,
                        expectedTarget = "banana",
                        expectedCondition = trial.condition,
                        expectedConditionTrialNumber = trial.conditionTrialNumber
                    )
                } else {
                    logger.handleCommand(command, eventTimestampMs = timestamp)
                }
                assertTrue(ended)
                return logger.pendingNoteToken()!!
            }

            val failureToken = startAndEnd("F")
            assertEquals(failureToken, logger.pendingNoteToken())
            assertEquals(failureToken, logger.pendingNoteToken())

            val storedRows = JSONArray(
                trialPreferences.getString("trials_$participantId", null)
            )
            val staleDuplicate = JSONObject(storedRows.getJSONObject(0).toString()).apply {
                put("notes_pending", false)
                put("note_token", "")
                put("note_resolved", false)
            }
            storedRows.put(staleDuplicate)
            val nextRevision =
                trialPreferences.getLong("state_revision_$participantId", 0L) + 1
            assertTrue(
                trialPreferences.edit()
                    .putString("trials_$participantId", storedRows.toString())
                    .putLong("state_revision_$participantId", nextRevision)
                    .commit()
            )

            ExperimentTrialLogger.expectedNextCondition(
                context,
                ExperimentDesign.load(context, participantId)
            )
            logger.printNextTrialSummary()
            logger = ExperimentTrialLogger.forCurrentSession(context)!!
            assertEquals(failureToken, logger.pendingNoteToken())
            assertTrue(
                logger.handleCommand(
                    "NOTE",
                    note = "after F",
                    noteToken = failureToken
                )
            )
            assertNull(logger.pendingNoteToken())
            assertFalse(
                logger.handleCommand(
                    "NOTE",
                    note = "duplicate",
                    noteToken = failureToken
                )
            )

            val participantFailureToken = startAndEnd("N")
            logger = ExperimentTrialLogger.forCurrentSession(context)!!
            assertEquals(participantFailureToken, logger.pendingNoteToken())
            assertTrue(
                logger.handleCommand(
                    "NOTE",
                    note = "after N",
                    noteToken = participantFailureToken
                )
            )

            val manualSuccessToken = startAndEnd("Y")
            assertTrue(
                logger.handleCommand(
                    "NOTE",
                    note = "after manual Y",
                    noteToken = manualSuccessToken
                )
            )

            val automaticSuccessToken = startAndEnd("Y", automatic = true)
            val design = ExperimentDesign.load(context, participantId)
            ExperimentTrialLogger.expectedNextCondition(context, design)
            logger.printNextTrialSummary()
            logger = ExperimentTrialLogger.forCurrentSession(context)!!
            assertEquals(automaticSuccessToken, logger.pendingNoteToken())
            assertTrue(
                logger.handleCommand(
                    "NOTE",
                    note = "after automatic Y",
                    noteToken = automaticSuccessToken
                )
            )
            assertNull(logger.pendingNoteToken())
            assertFalse(
                logger.handleCommand(
                    "NOTE",
                    note = "stale after automatic Y",
                    noteToken = automaticSuccessToken
                )
            )
        } finally {
            restore(sessionPreferences, sessionKeys, previousSessionValues)
            restore(trialPreferences, trialKeys, previousTrialValues)
            previousFiles.forEach { (file, contents) ->
                if (contents == null) {
                    file.delete()
                } else {
                    file.parentFile?.mkdirs()
                    file.writeBytes(contents)
                }
            }
        }
    }

    @Test
    fun trialRemainsActiveAcrossLoggerInstancesUntilExplicitEnd() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "4"
        val sessionPreferences =
            context.getSharedPreferences("experiment_session", Context.MODE_PRIVATE)
        val sessionKeys = listOf("mode", "participant_id", "condition")
        val previousSessionValues = snapshot(sessionPreferences, sessionKeys)
        val trialPreferences =
            context.getSharedPreferences("experiment_trial_logs", Context.MODE_PRIVATE)
        val trialKeys = participantTrialKeys(participantId)
        val previousTrialValues = snapshot(trialPreferences, trialKeys)
        val files = participantFiles(context, participantId)
        val previousFiles = files.associateWith { file ->
            if (file.exists()) file.readBytes() else null
        }

        try {
            clearState(sessionPreferences, sessionKeys)
            clearState(trialPreferences, trialKeys)
            files.forEach(File::delete)

            ExperimentSession.startExperiment(context, participantId)
            val commandLogger = ExperimentTrialLogger.forCurrentSession(context)!!
            val targetLogger = ExperimentTrialLogger.forCurrentSession(context)!!
            val accepted = targetLogger.acceptTarget("banana", 1_700_000_100_000L)
            assertTrue(accepted.accepted)
            assertTrue(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertEquals("banana", ExperimentTrialLogger.forCurrentSession(context)?.activeTrialTarget())
            val reloadedLogger = ExperimentTrialLogger.forCurrentSession(context)!!
            assertTrue(ExperimentTrialLogger.hasActiveTrial(context, participantId))

            assertTrue(reloadedLogger.handleCommand("T"))
            assertTrue(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertTrue(commandLogger.handleCommand("O"))
            assertTrue(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            val reselected = targetLogger.acceptTarget("banana", 1_700_000_100_500L)
            assertTrue(reselected.accepted)
            assertEquals(1, reselected.trial?.conditionTrialNumber)
            assertTrue(ExperimentTrialLogger.hasActiveTrial(context, participantId))

            assertTrue(commandLogger.handleCommand("F", eventTimestampMs = 1_700_000_101_000L))
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertNull(ExperimentTrialLogger.activeConditionTrialNumber(context, participantId))
            assertFalse(commandLogger.handleCommand("Y", eventTimestampMs = 1_700_000_102_000L))

            val noteToken = commandLogger.pendingNoteToken()!!
            assertTrue(commandLogger.handleCommand("NOTE", note = "", noteToken = noteToken))
            val csv = File(context.filesDir, "experiment_logs/participant_4.csv")
            val rows = csv.readLines().map(::parseCsvRow)
            assertEquals(2, rows.size)
            assertEquals("technical_failure", rows[1][13])
            assertEquals("1", rows[1][11])
            assertEquals("1", rows[1][12])
            val next = targetLogger.acceptTarget("banana", 1_700_000_103_000L)
            assertTrue(next.accepted)
            assertEquals(2, next.trial?.conditionTrialNumber)
        } finally {
            restore(sessionPreferences, sessionKeys, previousSessionValues)
            restore(trialPreferences, trialKeys, previousTrialValues)
            previousFiles.forEach { (file, contents) ->
                if (contents == null) {
                    file.delete()
                } else {
                    file.parentFile?.mkdirs()
                    file.writeBytes(contents)
                }
            }
        }
    }

    @Test
    fun resetParticipantRestartsOnlyThatParticipantsProgressAndKeepsHistory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "1"
        val otherParticipantId = "2"
        val sessionPreferences =
            context.getSharedPreferences("experiment_session", Context.MODE_PRIVATE)
        val sessionKeys = listOf("mode", "participant_id", "condition")
        val previousSessionValues = snapshot(sessionPreferences, sessionKeys)
        val trialPreferences =
            context.getSharedPreferences("experiment_trial_logs", Context.MODE_PRIVATE)
        val participantKeys = participantTrialKeys(participantId)
        val otherParticipantKeys = participantTrialKeys(otherParticipantId)
        val previousParticipantValues = snapshot(trialPreferences, participantKeys)
        val previousOtherParticipantValues = snapshot(trialPreferences, otherParticipantKeys)
        val files = participantFiles(context, participantId) +
            participantFiles(context, otherParticipantId)
        val previousFiles = files.associateWith { file ->
            if (file.exists()) file.readBytes() else null
        }

        try {
            clearState(sessionPreferences, sessionKeys)
            clearState(trialPreferences, participantKeys)
            File(context.filesDir, "experiment_logs/participant_1.csv").delete()

            ExperimentSession.startExperiment(context, participantId)
            val logger = ExperimentTrialLogger.forCurrentSession(context)!!
            val firstRequest = logger.acceptTarget("bottle", 1_700_000_000_000L)
            assertFalse(firstRequest.accepted)
            assertFalse(logger.handleCommand("resetparticipant", eventTimestampMs = 1_700_000_000_500L))
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertEquals(1, trialPreferences.getInt("invalid_target_count_1", 0))
            assertTrue(
                logger.handleCommand(
                    "resetparticipant",
                    expectedParticipantId = participantId
                )
            )
            assertEquals(0, trialPreferences.getInt("invalid_target_count_1", 0))
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertEquals(0, ExperimentSession.current(context).condition)

            val activeTrial = logger.acceptTarget("banana", 1_700_000_001_000L)
            assertTrue(activeTrial.accepted)
            assertTrue(
                logger.handleCommand(
                    "resetparticipant",
                    eventTimestampMs = 1_700_000_002_000L,
                    expectedParticipantId = participantId
                )
            )
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertFalse(ExperimentTrialLogger.hasPendingNote(context, participantId))
            assertEquals(0, ExperimentSession.current(context).condition)
            assertEquals(0, ExperimentTrialLogger.expectedNextCondition(
                context,
                ExperimentDesign.load(context, participantId)
            ))

            val restartedTrial = logger.acceptTarget("banana", 1_700_000_003_000L)
            assertTrue(restartedTrial.accepted)
            assertEquals(0, restartedTrial.trial?.condition)
            assertEquals(1, restartedTrial.trial?.conditionTrialNumber)
            assertTrue(logger.handleCommand("Y", eventTimestampMs = 1_700_000_004_000L))
            assertTrue(ExperimentTrialLogger.hasPendingNote(context, participantId))
            assertEquals(
                0,
                ExperimentTrialLogger.expectedNextCondition(
                    context,
                    ExperimentDesign.load(context, participantId)
                )
            )
            val staleLogger = ExperimentTrialLogger.forCurrentSession(context)!!
            assertTrue(staleLogger.pendingNoteToken()?.isNotBlank() == true)

            assertTrue(
                logger.handleCommand(
                    "resetparticipant",
                    eventTimestampMs = 1_700_000_005_000L,
                    expectedParticipantId = participantId
                )
            )
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertFalse(ExperimentTrialLogger.hasPendingNote(context, participantId))
            assertNull(logger.pendingNoteToken())
            assertNull(staleLogger.pendingNoteToken())
            assertEquals(0, ExperimentSession.current(context).condition)
            assertEquals(0, ExperimentTrialLogger.expectedNextCondition(
                context,
                ExperimentDesign.load(context, participantId)
            ))
            staleLogger.printParticipantStartupSummary()
            val recreatedLogger = ExperimentTrialLogger.forCurrentSession(context)!!
            assertNull(recreatedLogger.pendingNoteToken())
            assertEquals(
                0,
                ExperimentTrialLogger.expectedNextCondition(
                    context,
                    ExperimentDesign.load(context, participantId)
                )
            )
            recreatedLogger.printParticipantStartupSummary()

            val afterReset = recreatedLogger.acceptTarget("banana", 1_700_000_006_000L)
            assertTrue(afterReset.accepted)
            assertEquals(0, afterReset.trial?.condition)
            assertEquals(1, afterReset.trial?.conditionTrialNumber)

            val csv = File(context.filesDir, "experiment_logs/participant_1.csv")
            val rows = csv.readLines().map(::parseCsvRow)
            assertEquals(4, rows.size)
            assertEquals("", rows[1][13])
            assertEquals("0", rows[1][7])
            assertEquals("success", rows[2][13])
            assertEquals("0", rows[2][7])
            assertEquals("", rows[2][15])
            assertEquals("0", rows[3][1])
            assertEquals("1", rows[3][2])
            val conversationCsv =
                File(context.filesDir, "experiment_logs/participant_1_conversation.csv")
            val previousConversation = previousFiles[conversationCsv]
            val currentConversation =
                if (conversationCsv.exists()) conversationCsv.readBytes() else null
            assertTrue(
                if (previousConversation == null) {
                    currentConversation == null
                } else {
                    previousConversation.contentEquals(currentConversation ?: ByteArray(0))
                }
            )
            assertEquals(
                previousOtherParticipantValues,
                snapshot(trialPreferences, otherParticipantKeys)
            )
        } finally {
            restore(sessionPreferences, sessionKeys, previousSessionValues)
            restore(trialPreferences, participantKeys, previousParticipantValues)
            restore(trialPreferences, otherParticipantKeys, previousOtherParticipantValues)
            previousFiles.forEach { (file, contents) ->
                if (contents == null) {
                    file.delete()
                } else {
                    file.parentFile?.mkdirs()
                    file.writeBytes(contents)
                }
            }
        }
    }

    @Test
    fun resetAfterCompletedProgressRestartsFirstTrialAfterLoggerRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "1"
        val sessionPreferences =
            context.getSharedPreferences("experiment_session", Context.MODE_PRIVATE)
        val sessionKeys = listOf("mode", "participant_id", "condition")
        val previousSessionValues = snapshot(sessionPreferences, sessionKeys)
        val trialPreferences =
            context.getSharedPreferences("experiment_trial_logs", Context.MODE_PRIVATE)
        val trialKeys = participantTrialKeys(participantId)
        val previousTrialValues = snapshot(trialPreferences, trialKeys)
        val files = participantFiles(context, participantId)
        val previousFiles = files.associateWith { file ->
            if (file.exists()) file.readBytes() else null
        }

        try {
            clearState(sessionPreferences, sessionKeys)
            clearState(trialPreferences, trialKeys)
            files.forEach(File::delete)

            ExperimentSession.startExperiment(context, participantId)
            val design = ExperimentDesign.load(context, participantId)
            val logger = ExperimentTrialLogger.forCurrentSession(context)!!
            design.trialsInSessionOrder().forEachIndexed { index, planned ->
                val startTime = 1_700_000_200_000L + index * 3_000L
                val started = logger.acceptTarget("banana", startTime)
                assertTrue(started.accepted)
                assertEquals(planned.condition, started.trial?.condition)
                assertEquals(planned.conditionTrialNumber, started.trial?.conditionTrialNumber)
                assertTrue(
                    logger.handleCommand("F", eventTimestampMs = startTime + 1_000L)
                )
                val noteToken = logger.pendingNoteToken()!!
                assertTrue(
                    logger.handleCommand(
                        "NOTE",
                        eventTimestampMs = startTime + 2_000L,
                        note = "",
                        noteToken = noteToken
                    )
                )
            }

            assertTrue(logger.allPlannedTrialsComplete())
            assertNull(
                ExperimentTrialLogger.expectedNextCondition(context, design)
            )
            assertTrue(
                logger.handleCommand(
                    "resetparticipant",
                    expectedParticipantId = participantId
                )
            )

            val recreatedLogger = ExperimentTrialLogger.forCurrentSession(context)!!
            assertEquals(
                0,
                ExperimentTrialLogger.expectedNextCondition(context, design)
            )
            assertFalse(recreatedLogger.allPlannedTrialsComplete())
            val firstTrial = recreatedLogger.acceptTarget(
                "banana",
                1_700_000_400_000L
            )
            assertTrue(firstTrial.accepted)
            assertEquals(0, firstTrial.trial?.condition)
            assertEquals(1, firstTrial.trial?.conditionTrialNumber)
            assertFalse(recreatedLogger.allPlannedTrialsComplete())
            assertEquals(
                design.trialsInSessionOrder().size + 2,
                File(context.filesDir, "experiment_logs/participant_1.csv").readLines().size
            )
        } finally {
            restore(sessionPreferences, sessionKeys, previousSessionValues)
            restore(trialPreferences, trialKeys, previousTrialValues)
            previousFiles.forEach { (file, contents) ->
                if (contents == null) {
                    file.delete()
                } else {
                    file.parentFile?.mkdirs()
                    file.writeBytes(contents)
                }
            }
        }
    }

    @Test
    fun allEndOutcomesAdvanceAndNotesAreBoundToCompletedTrials() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "3"
        val sessionPreferences =
            context.getSharedPreferences("experiment_session", Context.MODE_PRIVATE)
        val sessionKeys = listOf("mode", "participant_id", "condition")
        val previousSessionValues = snapshot(sessionPreferences, sessionKeys)
        val trialPreferences =
            context.getSharedPreferences("experiment_trial_logs", Context.MODE_PRIVATE)
        val trialKeys = participantTrialKeys(participantId)
        val previousTrialValues = snapshot(trialPreferences, trialKeys)
        val files = participantFiles(context, participantId)
        val previousFiles = files.associateWith { file ->
            if (file.exists()) file.readBytes() else null
        }

        try {
            clearState(sessionPreferences, sessionKeys)
            clearState(trialPreferences, trialKeys)
            files.forEach(File::delete)

            val design = ExperimentDesign.load(context, participantId)
            assertEquals(listOf(0, 2, 1), design.conditionOrder)
            ExperimentSession.startExperiment(context, participantId)
            assertEquals(0, ExperimentSession.current(context).condition)
            assertFalse(ExperimentSession.setCondition(context, 2))
            val logger = ExperimentTrialLogger.forCurrentSession(context)!!
            val requestTime = 1_700_000_000_000L
            assertFalse(
                logger.handleCommand(
                    "NOTE",
                    note = "no pending trial",
                    noteToken = "stale-token"
                )
            )

            val invalidTarget = logger.acceptTarget("bottle", requestTime)
            assertFalse(invalidTarget.accepted)
            assertTrue(invalidTarget.clearRejectedTarget)
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))

            val first = logger.acceptTarget("banana", requestTime + 1_000L)
            assertTrue(first.accepted)
            assertEquals(1, first.trial?.conditionTrialNumber)
            assertTrue(logger.handleCommand("T"))
            assertTrue(logger.handleCommand("O"))
            assertTrue(logger.handleCommand("F", eventTimestampMs = requestTime + 2_000L))
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertFalse(logger.acceptTarget("banana", requestTime + 2_500L).accepted)
            val firstNoteToken = logger.pendingNoteToken()!!
            assertTrue(logger.handleCommand("NOTE", note = "", noteToken = firstNoteToken))
            assertFalse(
                logger.handleCommand(
                    "NOTE",
                    note = "duplicate empty note",
                    noteToken = firstNoteToken
                )
            )

            val second = logger.acceptTarget("banana", requestTime + 3_000L)
            assertTrue(second.accepted)
            assertEquals(2, second.trial?.conditionTrialNumber)
            assertTrue(logger.handleCommand("Y", eventTimestampMs = requestTime + 4_000L))
            val secondNoteToken = logger.pendingNoteToken()!!
            assertEquals(
                secondNoteToken,
                ExperimentTrialLogger.forCurrentSession(context)?.pendingNoteToken()
            )
            assertFalse(
                logger.handleCommand(
                    "NOTE",
                    note = "stale note from previous trial",
                    noteToken = firstNoteToken
                )
            )
            assertTrue(
                logger.handleCommand(
                    "NOTE",
                    note = "Bracelet disconnected, \"briefly\"",
                    noteToken = secondNoteToken
                )
            )
            assertFalse(
                logger.handleCommand(
                    "NOTE",
                    note = "duplicate note",
                    noteToken = secondNoteToken
                )
            )

            val conditionTwo = logger.acceptTarget("banana", requestTime + 5_000L)
            assertTrue(conditionTwo.accepted)
            assertEquals(2, conditionTwo.trial?.condition)
            assertEquals(1, conditionTwo.trial?.conditionTrialNumber)
            assertEquals("apple", conditionTwo.trial?.similarObject)
            assertEquals("L", conditionTwo.trial?.guidanceSide)
            val detectionTime = requestTime + 6_000L
            assertTrue(
                logger.recordAutomaticRecoverySuccess(
                    eventTimestampMs = detectionTime,
                    targetObject = "banana",
                    condition = 2,
                    conditionTrialNumber = 1
                )
            )
            assertTrue(logger.handleCommand("T"))
            assertTrue(logger.handleCommand("O"))
            assertTrue(logger.handleCommand("F", eventTimestampMs = requestTime + 7_000L))
            assertTrue(
                logger.handleCommand(
                    "NOTE",
                    note = "Bracelet disconnected, briefly",
                    noteToken = logger.pendingNoteToken()
                )
            )

            val conditionTwoSecond = logger.acceptTarget("banana", requestTime + 8_000L)
            assertTrue(conditionTwoSecond.accepted)
            assertEquals(2, conditionTwoSecond.trial?.condition)
            assertEquals(2, conditionTwoSecond.trial?.conditionTrialNumber)
            assertTrue(logger.handleCommand("N", eventTimestampMs = requestTime + 9_000L))
            assertTrue(
                logger.handleCommand(
                    "NOTE",
                    note = "",
                    noteToken = logger.pendingNoteToken()
                )
            )
            assertFalse(logger.handleCommand("Y", eventTimestampMs = requestTime + 10_000L))

            val csv = files.first { it.name == "participant_3.csv" }
            val rows = csv.readLines().map(::parseCsvRow)
            assertEquals(
                listOf(
                    "participant_id", "condition", "condition_trial_number", "target_position",
                    "similar_object", "guidance_side", "accepted_target_object",
                    "invalid_target_request_count", "trial_start_time", "recovery_success",
                    "recovery_success_time", "wrong_target_count", "overshoot_count", "outcome",
                    "trial_end_time", "notes"
                ),
                rows.first()
            )
            assertFalse(rows.first().contains("session_trial_number"))
            assertFalse(rows.first().contains("attempt"))
            assertEquals(5, rows.size)

            assertEquals("3", rows[1][0])
            assertEquals("0", rows[1][1])
            assertEquals("1", rows[1][2])
            assertEquals("1", rows[1][7])
            assertEquals("1", rows[1][11])
            assertEquals("1", rows[1][12])
            assertEquals("technical_failure", rows[1][13])
            assertEquals("", rows[1][15])

            assertEquals("2", rows[2][2])
            assertEquals("success", rows[2][13])

            assertEquals("2", rows[3][1])
            assertEquals("1", rows[3][2])
            assertEquals("true", rows[3][9])
            assertEquals(ExperimentTrialLogger.formatTimestamp(detectionTime), rows[3][10])
            assertEquals("1", rows[3][11])
            assertEquals("1", rows[3][12])
            assertEquals("technical_failure", rows[3][13])
            assertEquals("Bracelet disconnected, \"briefly\"", rows[3][15])

            assertEquals("2", rows[4][1])
            assertEquals("2", rows[4][2])
            assertEquals("participant_failure", rows[4][13])
            assertEquals("", rows[4][15])

            val nextPlannedTrial = ExperimentDesign.nextTrial(
                design,
                rows.drop(1).map { row ->
                    TrialProgress(row[1].toInt(), row[2].toInt(), row[13])
                }
            )
            assertEquals(2, nextPlannedTrial?.condition)
            assertEquals(3, nextPlannedTrial?.conditionTrialNumber)
        } finally {
            restore(sessionPreferences, sessionKeys, previousSessionValues)
            restore(trialPreferences, trialKeys, previousTrialValues)
            previousFiles.forEach { (file, contents) ->
                if (contents == null) {
                    file.delete()
                } else {
                    file.parentFile?.mkdirs()
                    file.writeBytes(contents)
                }
            }
        }
    }

    @Test
    fun designAssetContainsAllParticipantsAndConditionTwoPairs() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (participantId in 1..15) {
            val design = ExperimentDesign.load(context, participantId.toString())
            assertEquals("banana", design.trial(0, 1)?.targetObject)
            assertEquals(12, design.trialsByCondition.getValue(0).size)
            assertEquals(12, design.trialsByCondition.getValue(1).size)
            assertEquals(12, design.trialsByCondition.getValue(2).size)
            design.trialsByCondition.getValue(2).forEach { trial ->
                assertEquals("apple", trial.similarObject)
                assertTrue(trial.guidanceSide == "L" || trial.guidanceSide == "R")
            }
        }
    }

    private fun participantTrialKeys(participantId: String): List<String> = buildList {
        add("trials_$participantId")
        add("active_planned_trial_$participantId")
        add("invalid_target_count_$participantId")
        add("progression_generation_$participantId")
        add("state_revision_$participantId")
        add("legacy_cleanup_$participantId")
        (0..2).forEach { condition ->
            add("trials_${participantId}_$condition")
            add("active_trial_${participantId}_$condition")
        }
    }

    private fun participantFiles(context: Context, participantId: String): List<File> {
        val logDirectory = File(context.filesDir, "experiment_logs")
        return listOf(
            File(logDirectory, "participant_$participantId.csv"),
            File(logDirectory, "participant_${participantId}_conversation.csv")
        ) + (0..2).map { condition ->
            File(logDirectory, "participant_${participantId}_condition_$condition.csv")
        }
    }

    private fun parseCsvRow(row: String): List<String> {
        val values = mutableListOf<String>()
        var index = 0
        while (index < row.length) {
            require(row[index] == '"')
            val value = StringBuilder()
            index++
            while (index < row.length) {
                if (row[index] == '"' && index + 1 < row.length && row[index + 1] == '"') {
                    value.append('"')
                    index += 2
                } else if (row[index] == '"') {
                    index++
                    break
                } else {
                    value.append(row[index++])
                }
            }
            values += value.toString()
            if (index < row.length) {
                require(row[index] == ',')
                index++
            }
        }
        return values
    }

    private fun snapshot(
        preferences: SharedPreferences,
        keys: List<String>
    ): Map<String, Any?> = keys.mapNotNull { key ->
        preferences.all[key]?.let { key to it }
    }.toMap()

    private fun clearState(preferences: SharedPreferences, keys: List<String>) {
        val editor = preferences.edit()
        keys.forEach(editor::remove)
        assertTrue(editor.commit())
    }

    private fun restore(
        preferences: SharedPreferences,
        keys: List<String>,
        values: Map<String, Any?>
    ) {
        val editor = preferences.edit()
        keys.forEach(editor::remove)
        values.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                null -> editor.remove(key)
            }
        }
        assertTrue(editor.commit())
    }
}
