package com.example.hans

import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.hans.ai.LocalHansBrain
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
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

            val csv = File(context.filesDir, "experiment_logs/participant_4.csv")
            val rows = csv.readLines().map(::parseCsvRow)
            assertEquals(2, rows.size)
            assertFalse(rows.first().contains("notes"))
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
    fun endTrialBroadcastAcknowledgesLoggerOutcomeAndRejectsMissingActiveTrial() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "15"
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

            fun sendCommand(command: String, receiverCount: Int = 1): Triple<Int, String?, Int> {
                var outcomeCallbackCount = 0
                val receivers = (0 until receiverCount).map {
                    ExperimentCommandReceiver(
                        logger = logger,
                        targetObject = { "banana" },
                        onClose = {},
                        onTrialEnded = { outcomeCallbackCount++ }
                    )
                }
                receivers.forEach { receiver ->
                    val filter = IntentFilter(ExperimentTrialLogger.COMMAND_ACTION)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                    } else {
                        @Suppress("DEPRECATION")
                        context.registerReceiver(receiver, filter)
                    }
                }

                val resultLatch = CountDownLatch(1)
                var resultCode = -1
                var resultData: String? = null
                val resultReceiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        resultCode = getResultCode()
                        resultData = getResultData()
                        resultLatch.countDown()
                    }
                }
                try {
                    val intent = Intent(ExperimentTrialLogger.COMMAND_ACTION)
                        .setPackage(context.packageName)
                        .putExtra(ExperimentCommandReceiver.EXTRA_COMMAND, command)
                    context.sendOrderedBroadcast(
                        intent,
                        null,
                        resultReceiver,
                        null,
                        0,
                        null,
                        null
                    )
                    assertTrue(resultLatch.await(5, TimeUnit.SECONDS))
                    return Triple(resultCode, resultData, outcomeCallbackCount)
                } finally {
                    receivers.forEach(context::unregisterReceiver)
                }
            }

            listOf(
                "N" to "participant_failure",
                "F" to "technical_failure",
                "Y" to "success"
            ).forEachIndexed { index, (command, outcome) ->
                assertTrue(
                    logger.acceptTarget(
                        "banana",
                        1_700_000_500_000L + index * 2_000L
                    ).accepted
                )
                val accepted = sendCommand(command, receiverCount = 2)
                assertEquals(1, accepted.first)
                assertEquals("TRIAL_ENDED:$outcome", accepted.second)
                assertEquals(1, accepted.third)
                assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))

                val rejected = sendCommand(command)
                assertEquals(0, rejected.first)
                assertEquals("REJECTED:$command", rejected.second)
                assertEquals(0, rejected.third)
            }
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
    fun repeatedBananaSelectionLogsAndStartsOnlyOneTrial() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "14"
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
            val logBefore = readExperimentLoggerLogcat()
            val requestTime = 1_700_000_700_000L

            val first = logger.acceptTarget("banana", requestTime)
            assertTrue(first.accepted)
            assertEquals(1, first.trial?.conditionTrialNumber)

            val duplicateDelivery = logger.acceptTarget("banana", requestTime)
            assertTrue(duplicateDelivery.accepted)
            assertEquals(1, duplicateDelivery.trial?.conditionTrialNumber)

            val logAfter = readExperimentLoggerLogcat()
            assertEquals(
                1,
                countOccurrences(logAfter, "Target accepted: banana") -
                    countOccurrences(logBefore, "Target accepted: banana")
            )
            assertEquals(
                1,
                countOccurrences(logAfter, "TRIAL STARTED:") -
                    countOccurrences(logBefore, "TRIAL STARTED:")
            )

            val records = JSONArray(trialPreferences.getString("trials_$participantId", "[]"))
            assertEquals(1, records.length())
            assertTrue(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertEquals(1, ExperimentTrialLogger.activeConditionTrialNumber(context, participantId))
            assertEquals(0, trialPreferences.getInt("invalid_target_count_$participantId", 0))

            val rows = File(context.filesDir, "experiment_logs/participant_14.csv")
                .readLines()
                .map(::parseCsvRow)
            assertEquals(2, rows.size)
            assertEquals("14", rows[1][0])
            assertEquals("0", rows[1][1])
            assertEquals("1", rows[1][2])
            assertEquals("0", rows[1][7])
            assertEquals("0", rows[1][11])
            assertEquals("0", rows[1][12])
            assertEquals("", rows[1][13])
            assertFalse(logger.allPlannedTrialsComplete())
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
            assertEquals(
                0,
                ExperimentTrialLogger.expectedNextCondition(
                    context,
                    ExperimentDesign.load(context, participantId)
                )
            )
            assertTrue(
                logger.handleCommand(
                    "resetparticipant",
                    eventTimestampMs = 1_700_000_005_000L,
                    expectedParticipantId = participantId
                )
            )
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertEquals(0, ExperimentSession.current(context).condition)
            assertEquals(0, ExperimentTrialLogger.expectedNextCondition(
                context,
                ExperimentDesign.load(context, participantId)
            ))
            logger.printParticipantStartupSummary()
            val recreatedLogger = ExperimentTrialLogger.forCurrentSession(context)!!
            assertEquals(
                0,
                ExperimentTrialLogger.expectedNextCondition(
                    context,
                    ExperimentDesign.load(context, participantId)
                )
            )
            assertFalse(
                trialPreferences.getString("trials_$participantId", "").orEmpty()
                    .contains("note")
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
    fun resetAfterCompletedProgressRestartsFirstTrialWithoutNotes() {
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
            val csvRows =
                File(context.filesDir, "experiment_logs/participant_1.csv").readLines()
            assertEquals(design.trialsInSessionOrder().size + 2, csvRows.size)
            assertFalse(parseCsvRow(csvRows.first()).contains("notes"))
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
    fun allEndOutcomesAdvanceImmediatelyWithoutNoteState() {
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

            val second = logger.acceptTarget("banana", requestTime + 3_000L)
            assertTrue(second.accepted)
            assertEquals(2, second.trial?.conditionTrialNumber)
            assertTrue(logger.handleCommand("Y", eventTimestampMs = requestTime + 4_000L))

            val conditionTwo = logger.acceptTarget("banana", requestTime + 5_000L)
            assertTrue(conditionTwo.accepted)
            assertEquals(2, conditionTwo.trial?.condition)
            assertEquals(1, conditionTwo.trial?.conditionTrialNumber)
            assertEquals("apple", conditionTwo.trial?.similarObject)
            assertEquals("L", conditionTwo.trial?.guidanceSide)
            assertTrue(logger.recordActualGuidanceSide("RIGHT"))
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

            val conditionTwoSecond = logger.acceptTarget("banana", requestTime + 8_000L)
            assertTrue(conditionTwoSecond.accepted)
            assertEquals(2, conditionTwoSecond.trial?.condition)
            assertEquals(2, conditionTwoSecond.trial?.conditionTrialNumber)
            assertTrue(logger.handleCommand("N", eventTimestampMs = requestTime + 9_000L))
            assertTrue(logger.acceptTarget("banana", requestTime + 10_000L).accepted)
            assertFalse(logger.handleCommand("Y", eventTimestampMs = requestTime + 10_000L))

            val csv = files.first { it.name == "participant_3.csv" }
            val rows = csv.readLines().map(::parseCsvRow)
            assertEquals(
                listOf(
                    "participant_id", "condition", "condition_trial_number", "target_position",
                    "similar_object", "guidance_side", "accepted_target_object",
                    "invalid_target_request_count", "trial_start_time", "recovery_success",
                    "recovery_success_time", "wrong_target_count", "overshoot_count", "outcome",
                    "trial_end_time", "actual_guidance_side"
                ),
                rows.first()
            )
            assertFalse(rows.first().contains("notes"))
            assertFalse(rows.first().contains("session_trial_number"))
            assertFalse(rows.first().contains("attempt"))
            assertEquals(6, rows.size)
            assertFalse(
                trialPreferences.getString("trials_$participantId", "").orEmpty()
                    .contains("note")
            )

            assertEquals("3", rows[1][0])
            assertEquals("0", rows[1][1])
            assertEquals("1", rows[1][2])
            assertEquals("1", rows[1][7])
            assertEquals("1", rows[1][11])
            assertEquals("1", rows[1][12])
            assertEquals("technical_failure", rows[1][13])
            assertTrue(rows[1][14].isNotBlank())

            assertEquals("2", rows[2][2])
            assertEquals("success", rows[2][13])

            assertEquals("2", rows[3][1])
            assertEquals("1", rows[3][2])
            assertEquals("L", rows[3][5])
            assertEquals("RIGHT", rows[3][15])
            assertEquals("true", rows[3][9])
            assertEquals(ExperimentTrialLogger.formatTimestamp(detectionTime), rows[3][10])
            assertEquals("1", rows[3][11])
            assertEquals("1", rows[3][12])
            assertEquals("technical_failure", rows[3][13])
            assertTrue(rows[3][14].isNotBlank())

            assertEquals("2", rows[4][1])
            assertEquals("2", rows[4][2])
            assertEquals("participant_failure", rows[4][13])
            assertTrue(rows[4][14].isNotBlank())
            assertEquals("2", rows[5][1])
            assertEquals("3", rows[5][2])
            assertEquals("", rows[5][13])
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

    private fun readExperimentLoggerLogcat(): String {
        val descriptor = InstrumentationRegistry.getInstrumentation()
            .uiAutomation
            .executeShellCommand("logcat -d -s ExperimentLogger:I")
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor)
            .bufferedReader()
            .use { it.readText() }
    }

    private fun countOccurrences(text: String, value: String): Int =
        text.split(value).size - 1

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
