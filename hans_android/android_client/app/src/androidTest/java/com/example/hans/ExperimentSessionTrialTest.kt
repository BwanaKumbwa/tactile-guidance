package com.example.hans

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperimentSessionTrialTest {
    @Test
    fun conditionChangesAreLockedDuringTrialsAndNumberingIsParticipantWide() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "test_${UUID.randomUUID()}"
        val sessionPreferences =
            context.getSharedPreferences("experiment_session", android.content.Context.MODE_PRIVATE)
        val sessionKeys = listOf("mode", "participant_id", "condition")
        val previousSessionValues = sessionKeys.associateWith { sessionPreferences.all[it] }
        val logPreferences =
            context.getSharedPreferences("experiment_trial_logs", android.content.Context.MODE_PRIVATE)
        val participantKeys = listOf(
            "trials_$participantId",
            "active_trial_$participantId",
            "legacy_cleanup_$participantId"
        )
        val csv = File(
            context.filesDir,
            "experiment_logs/participant_${participantId}.csv"
        )

        try {
            ExperimentSession.startExperiment(context, participantId)
            assertEquals(0, ExperimentSession.current(context).condition)

            val logger = ExperimentTrialLogger.forCurrentSession(context)
            assertNotNull(logger)
            assertTrue(logger!!.handleCommand("S", "cup"))
            assertTrue(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertFalse(ExperimentSession.setCondition(context, 1))
            assertEquals(0, ExperimentSession.current(context).condition)
            assertTrue(logger.handleCommand("C"))
            assertTrue(ExperimentTrialLogger.hasActiveTrial(context, participantId))
            assertFalse(ExperimentSession.setCondition(context, 1))
            assertTrue(logger.handleCommand("Y"))

            assertTrue(ExperimentSession.setCondition(context, 1))
            assertEquals(participantId, ExperimentSession.current(context).participantId)
            assertTrue(logger.handleCommand("S", "bottle"))
            assertTrue(logger.handleCommand("N"))
            assertFalse(ExperimentTrialLogger.hasActiveTrial(context, participantId))

            val rows = csv.readLines()
            assertEquals(3, rows.size)
            assertEquals("0", rows[1].split(',')[1].trim('"'))
            assertEquals("1", rows[1].split(',')[2].trim('"'))
            assertEquals("1", rows[2].split(',')[1].trim('"'))
            assertEquals("2", rows[2].split(',')[2].trim('"'))

            ExperimentSession.selectUsage(context)
            assertNull(ExperimentTrialLogger.forCurrentSession(context))
        } finally {
            val editor = sessionPreferences.edit()
            sessionKeys.forEach { key ->
                when (val value = previousSessionValues[key]) {
                    null -> editor.remove(key)
                    is String -> editor.putString(key, value)
                    is Int -> editor.putInt(key, value)
                }
            }
            editor.commit()
            logPreferences.edit().also { cleanup ->
                participantKeys.forEach(cleanup::remove)
            }.commit()
            csv.delete()
        }
    }

    @Test
    fun migratesConditionSpecificRecordsIntoOneParticipantCsv() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "migration_${UUID.randomUUID()}"
        val sessionPreferences =
            context.getSharedPreferences("experiment_session", Context.MODE_PRIVATE)
        val sessionKeys = listOf("mode", "participant_id", "condition")
        val previousSessionValues = sessionKeys.associateWith { sessionPreferences.all[it] }
        val logPreferences =
            context.getSharedPreferences("experiment_trial_logs", Context.MODE_PRIVATE)
        val participantKeys = buildList {
            add("trials_$participantId")
            add("active_trial_$participantId")
            add("legacy_cleanup_$participantId")
            (0..2).forEach { condition ->
                add("trials_${participantId}_$condition")
                add("active_trial_${participantId}_$condition")
            }
        }
        val logDirectory = File(context.filesDir, "experiment_logs")
        val unifiedCsv = File(logDirectory, "participant_${participantId}.csv")
        val legacyCsvs = (0..2).map {
            File(logDirectory, "participant_${participantId}_condition_$it.csv")
        }

        try {
            logDirectory.mkdirs()
            legacyCsvs.take(2).forEach { it.writeText("legacy csv") }
            logPreferences.edit()
                .putString(
                    "trials_${participantId}_0",
                    JSONArray().put(legacyRecord(participantId, 0, 1, "2026-01-01T10:00:00.000Z"))
                        .toString()
                )
                .putString(
                    "trials_${participantId}_1",
                    JSONArray().put(legacyRecord(participantId, 1, 1, "2026-01-01T10:01:00.000Z"))
                        .toString()
                )
                .putInt("active_trial_${participantId}_0", 0)
                .putInt("active_trial_${participantId}_1", 0)
                .commit()

            ExperimentSession.startExperiment(context, participantId)
            assertEquals(0, ExperimentSession.current(context).condition)
            assertNotNull(ExperimentTrialLogger.forCurrentSession(context))

            val rows = unifiedCsv.readLines()
            assertEquals(3, rows.size)
            assertEquals("0", rows[1].split(',')[1].trim('"'))
            assertEquals("1", rows[1].split(',')[2].trim('"'))
            assertEquals("1", rows[2].split(',')[1].trim('"'))
            assertEquals("2", rows[2].split(',')[2].trim('"'))
            assertTrue(legacyCsvs.none { it.exists() })
        } finally {
            val editor = sessionPreferences.edit()
            sessionKeys.forEach { key ->
                when (val value = previousSessionValues[key]) {
                    null -> editor.remove(key)
                    is String -> editor.putString(key, value)
                    is Int -> editor.putInt(key, value)
                }
            }
            editor.commit()
            logPreferences.edit().also { cleanup ->
                participantKeys.forEach(cleanup::remove)
            }.commit()
            unifiedCsv.delete()
            legacyCsvs.forEach { it.delete() }
        }
    }

    @Test
    fun automaticTrialEventsAreTimestampedIdempotentAndBoundToTheStartedTrial() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "automatic_${UUID.randomUUID()}"
        val sessionPreferences =
            context.getSharedPreferences("experiment_session", Context.MODE_PRIVATE)
        val sessionKeys = listOf("mode", "participant_id", "condition")
        val previousSessionValues = sessionKeys.associateWith { sessionPreferences.all[it] }
        val logPreferences =
            context.getSharedPreferences("experiment_trial_logs", Context.MODE_PRIVATE)
        val participantKeys = listOf(
            "trials_$participantId",
            "active_trial_$participantId",
            "legacy_cleanup_$participantId"
        )
        val csv = File(context.filesDir, "experiment_logs/participant_$participantId.csv")

        try {
            ExperimentSession.startExperiment(context, participantId)
            assertTrue(ExperimentSession.setCondition(context, 1))
            val logger = ExperimentTrialLogger.forCurrentSession(context)!!

            val requestTime = 1_700_000_000_000L
            val firstDetectionTime = requestTime + 2_500L
            assertTrue(logger.handleCommand("S", "bottle", eventTimestampMs = requestTime))
            assertTrue(logger.recordAutomaticRecoverySuccess(
                firstDetectionTime,
                "bottle",
                condition = 1,
                trialNumber = 1
            ))
            assertTrue(logger.recordAutomaticRecoverySuccess(
                firstDetectionTime + 8_000L,
                "bottle",
                condition = 1,
                trialNumber = 1
            ))

            logger.handleCommand(
                command = "Y",
                targetObject = "bottle",
                eventTimestampMs = requestTime + 4_000L,
                expectedTarget = "bottle",
                expectedTrialNumber = 1
            )
            logger.handleCommand("S", "cup", eventTimestampMs = requestTime + 5_000L)
            assertEquals(2, ExperimentTrialLogger.activeTrialNumber(context, participantId))

            logger.handleCommand(
                command = "Y",
                targetObject = "bottle",
                eventTimestampMs = requestTime + 6_000L,
                expectedTarget = "bottle",
                expectedTrialNumber = 1
            )
            assertEquals(2, ExperimentTrialLogger.activeTrialNumber(context, participantId))
            logger.handleCommand("Y", "cup", eventTimestampMs = requestTime + 7_000L)
            assertNull(ExperimentTrialLogger.activeTrialNumber(context, participantId))

            val rows = csv.readLines().drop(1).map { row ->
                row.split(",").map { it.trim('"') }
            }
            assertEquals(2, rows.size)
            assertEquals(ExperimentTrialLogger.formatTimestamp(requestTime), rows[0][4])
            assertEquals(ExperimentTrialLogger.formatTimestamp(firstDetectionTime), rows[0][6])
            assertEquals(ExperimentTrialLogger.formatTimestamp(requestTime + 4_000L), rows[0][10])
            assertEquals(ExperimentTrialLogger.formatTimestamp(requestTime + 7_000L), rows[1][10])
        } finally {
            val editor = sessionPreferences.edit()
            sessionKeys.forEach { key ->
                when (val value = previousSessionValues[key]) {
                    null -> editor.remove(key)
                    is String -> editor.putString(key, value)
                    is Int -> editor.putInt(key, value)
                }
            }
            editor.commit()
            logPreferences.edit().also { cleanup ->
                participantKeys.forEach(cleanup::remove)
            }.commit()
            csv.delete()
        }
    }

    @Test
    fun conversationCsvIsSeparateAndIncludesTrialMetadataOnlyInExperimentMode() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val participantId = "conversation_${UUID.randomUUID()}"
        val sessionPreferences =
            context.getSharedPreferences("experiment_session", Context.MODE_PRIVATE)
        val sessionKeys = listOf("mode", "participant_id", "condition")
        val previousSessionValues = sessionKeys.associateWith { sessionPreferences.all[it] }
        val trialPreferences =
            context.getSharedPreferences("experiment_trial_logs", Context.MODE_PRIVATE)
        val trialKeys = listOf(
            "trials_$participantId",
            "active_trial_$participantId",
            "legacy_cleanup_$participantId"
        )
        val conversationCsv = File(
            context.filesDir,
            "experiment_logs/participant_${participantId}_conversation.csv"
        )
        val trialCsv = File(context.filesDir, "experiment_logs/participant_$participantId.csv")

        try {
            ExperimentSession.startExperiment(context, participantId)
            ExperimentTrialLogger.forCurrentSession(context)!!
                .handleCommand("S", "cup", eventTimestampMs = 1_700_000_000_000L)
            val logger = ExperimentConversationCsv.forCurrentSession(context)!!
            val entry = logger.captureEntry(
                speaker = "user",
                text = "I said, \"find cup\"",
                epochMillis = 1_700_000_001_000L
            )!!
            logger.append(entry)

            val rows = conversationCsv.readLines()
            assertEquals(
                "timestamp,participant_id,trial_number,condition,speaker,text",
                rows.first()
            )
            assertTrue(rows[1].contains("\"1\",\"0\",\"user\",\"I said, \"\"find cup\"\"\""))
            assertTrue(trialCsv.exists())

            ExperimentSession.selectUsage(context)
            assertNull(ExperimentConversationCsv.forCurrentSession(context))
        } finally {
            val editor = sessionPreferences.edit()
            sessionKeys.forEach { key ->
                when (val value = previousSessionValues[key]) {
                    null -> editor.remove(key)
                    is String -> editor.putString(key, value)
                    is Int -> editor.putInt(key, value)
                }
            }
            editor.commit()
            trialPreferences.edit().also { cleanup ->
                trialKeys.forEach(cleanup::remove)
            }.commit()
            conversationCsv.delete()
            trialCsv.delete()
        }
    }

    private fun legacyRecord(
        participantId: String,
        condition: Int,
        trialNumber: Int,
        trialStartTime: String
    ) = JSONObject()
        .put("participant_id", participantId)
        .put("condition", condition)
        .put("trial_number", trialNumber)
        .put("target_object", "cup")
        .put("trial_start_time", trialStartTime)
        .put("recovery_success", false)
        .put("recovery_success_time", "")
        .put("wrong_target_count", 0)
        .put("overshoot_count", 0)
        .put("outcome", "success")
        .put("trial_end_time", trialStartTime)
}
