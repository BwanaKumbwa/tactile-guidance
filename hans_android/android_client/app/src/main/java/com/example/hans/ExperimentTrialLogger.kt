package com.example.hans

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class ExperimentTrialLogger private constructor(
    context: Context,
    private val participantId: String
) {
    private val appContext = context.applicationContext
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val storageKey = "trials_$participantId"
    private val activeTrialKey = "active_trial_$participantId"
    private val legacyCleanupKey = "legacy_cleanup_$participantId"
    private val logDirectory = File(context.filesDir, "experiment_logs")
    private val csv = AtomicFile(
        File(
            logDirectory,
            "participant_${fileSafe(participantId)}.csv"
        ).also {
            if (!logDirectory.exists() && !logDirectory.mkdirs()) {
                throw IllegalStateException("Could not create experiment log directory")
            }
        }
    )
    private var cleanupLegacyCsvs = preferences.getBoolean(legacyCleanupKey, false)
    private val records = loadRecords()
    private var activeTrialNumber = preferences.getInt(activeTrialKey, NO_ACTIVE_TRIAL)

    init {
        persist()
        if (cleanupLegacyCsvs) cleanupLegacyCsvFiles()
        Log.i(TAG, "Experiment CSV: ${csv.baseFile.absolutePath}")
    }

    @Throws(IOException::class)
    fun handleCommand(
        command: String,
        targetObject: String = "NA",
        onTrialStarted: () -> Unit = {},
        eventTimestampMs: Long = System.currentTimeMillis(),
        expectedTarget: String? = null,
        expectedCondition: Int? = null,
        expectedTrialNumber: Int? = null
    ): Boolean {
        synchronized(ExperimentSession.stateLock) {
            val normalized = command.trim().uppercase(Locale.ROOT)
            if (normalized.length != 1) return false

            when (normalized[0]) {
                'S' -> if (startTrial(targetObject, eventTimestampMs)) onTrialStarted()
                'R' -> recordRecoverySuccess(eventTimestampMs, expectedTarget, expectedCondition)
                'T' -> incrementWrongTargetCount()
                'O' -> incrementOvershootCount()
                'Y' -> endTrial("success", eventTimestampMs, expectedTrialNumber, expectedTarget)
                'N' -> endTrial("participant_failure", eventTimestampMs)
                'F' -> endTrial("system_failure", eventTimestampMs)
                'C' -> closeSession()
                else -> return false
            }
            return true
        }
    }

    @Throws(IOException::class)
    fun recordAutomaticRecoverySuccess(
        eventTimestampMs: Long,
        targetObject: String,
        condition: Int,
        trialNumber: Int
    ): Boolean = synchronized(ExperimentSession.stateLock) {
        if (condition !in setOf(1, 2)) return@synchronized false
        recordRecoverySuccess(
            eventTimestampMs = eventTimestampMs,
            expectedTarget = targetObject,
            expectedCondition = condition,
            expectedTrialNumber = trialNumber
        )
    }

    private fun startTrial(targetObject: String, eventTimestampMs: Long): Boolean {
        if (activeRecord() != null) {
            Log.w(TAG, "A trial is already active")
            return false
        }

        val condition = ExperimentSession.current(appContext).condition ?: 0
        val record = TrialRecord(
            participantId = participantId,
            condition = condition,
            trialNumber = (records.maxOfOrNull { it.trialNumber } ?: 0) + 1,
            targetObject = targetObject.takeUnless { it.isBlank() || it.equals("none", true) } ?: "NA",
            trialStartTime = formatTimestamp(eventTimestampMs)
        )
        records.add(record)
        activeTrialNumber = record.trialNumber
        persist()
        Log.i(TAG, "Trial ${record.trialNumber} started")
        return true
    }

    private fun recordRecoverySuccess(
        eventTimestampMs: Long,
        expectedTarget: String?,
        expectedCondition: Int?,
        expectedTrialNumber: Int? = null
    ): Boolean {
        val record = activeRecord()
        if (record == null) {
            commandWithoutTrial('R')
            return false
        }
        if (expectedTrialNumber != null && record.trialNumber != expectedTrialNumber) return false
        if (expectedTarget != null && !record.targetObject.equals(expectedTarget, ignoreCase = true)) {
            return false
        }
        if (expectedCondition != null && record.condition != expectedCondition) return false
        if (record.recoverySuccess) return true
        record.recoverySuccess = true
        record.recoverySuccessTime = formatTimestamp(eventTimestampMs)
        persist()
        Log.i(TAG, "Recovery success recorded")
        return true
    }

    private fun incrementWrongTargetCount() {
        val record = activeRecord() ?: return commandWithoutTrial('T')
        record.wrongTargetCount++
        persist()
        Log.i(TAG, "Wrong target count: ${record.wrongTargetCount}")
    }

    private fun incrementOvershootCount() {
        val record = activeRecord() ?: return commandWithoutTrial('O')
        record.overshootCount++
        persist()
        Log.i(TAG, "Overshoot count: ${record.overshootCount}")
    }

    private fun endTrial(
        outcome: String,
        eventTimestampMs: Long,
        expectedTrialNumber: Int? = null,
        expectedTarget: String? = null
    ) {
        val record = activeRecord() ?: return commandWithoutTrial(outcome.first())
        if (expectedTrialNumber != null && record.trialNumber != expectedTrialNumber) {
            Log.w(TAG, "Command ${outcome.first()} ignored: active trial changed")
            return
        }
        if (expectedTarget != null && !record.targetObject.equals(expectedTarget, ignoreCase = true)) {
            Log.w(TAG, "Command ${outcome.first()} ignored: target does not match active trial")
            return
        }
        record.outcome = outcome
        record.trialEndTime = formatTimestamp(eventTimestampMs)
        activeTrialNumber = NO_ACTIVE_TRIAL
        persist()
        Log.i(TAG, "Trial ${record.trialNumber} ended: $outcome")
    }

    private fun closeSession() {
        persist()
        Log.i(TAG, "Experiment session saved and closed")
    }

    private fun commandWithoutTrial(command: Char) {
        Log.w(TAG, "Command $command ignored: no active trial")
    }

    private fun activeRecord(): TrialRecord? =
        records.lastOrNull { it.trialNumber == activeTrialNumber }

    private fun loadRecords(): MutableList<TrialRecord> {
        preferences.getString(storageKey, null)?.let { return decodeRecords(it) }

        val legacyRecords = (0..2).flatMap { condition ->
            val encoded = preferences.getString("trials_${participantId}_$condition", null)
                ?: return@flatMap emptyList()
            decodeRecords(encoded)
        }
        if (legacyRecords.isEmpty()) return mutableListOf()

        val orderedRecords = legacyRecords.sortedWith(
            compareBy<TrialRecord>({ it.trialStartTime }, { it.condition }, { it.trialNumber })
        )
        val migratedRecords = orderedRecords.mapIndexed { index, record ->
            record.copy(trialNumber = index + 1)
        }.toMutableList()
        val activeLegacyTrial = (0..2).mapNotNull { condition ->
            val trialNumber = preferences.getInt(
                "active_trial_${participantId}_$condition",
                NO_ACTIVE_TRIAL
            )
            orderedRecords.firstOrNull {
                it.condition == condition && it.trialNumber == trialNumber
            }
        }.maxByOrNull { it.trialStartTime }
        val activeNumber = activeLegacyTrial?.let {
            orderedRecords.indexOf(it) + 1
        } ?: NO_ACTIVE_TRIAL

        cleanupLegacyCsvs = true
        val editor = preferences.edit()
            .putString(storageKey, encodeRecords(migratedRecords))
            .putInt(activeTrialKey, activeNumber)
            .putBoolean(legacyCleanupKey, true)
        (0..2).forEach { condition ->
            editor.putInt("active_trial_${participantId}_$condition", NO_ACTIVE_TRIAL)
        }
        if (!editor.commit()) {
            throw IllegalStateException("Could not migrate experiment trial records")
        }
        return migratedRecords
    }

    private fun decodeRecords(encoded: String): MutableList<TrialRecord> {
        val rows = JSONArray(encoded)
        return MutableList(rows.length()) { index ->
            TrialRecord.fromJson(rows.getJSONObject(index))
        }
    }

    private fun encodeRecords(trialRecords: List<TrialRecord>): String =
        JSONArray().apply {
            trialRecords.forEach { put(it.toJson()) }
        }.toString()

    private fun cleanupLegacyCsvFiles() {
        val allDeleted = (0..2).all { condition ->
            val legacyFile = File(
                logDirectory,
                "participant_${fileSafe(participantId)}_condition_$condition.csv"
            )
            !legacyFile.exists() || legacyFile.delete()
        }
        if (!allDeleted) {
            Log.e(TAG, "Could not remove all legacy condition CSVs for participant $participantId")
            return
        }
        if (preferences.edit().putBoolean(legacyCleanupKey, false).commit()) {
            cleanupLegacyCsvs = false
        } else {
            Log.e(TAG, "Could not save legacy CSV migration state for participant $participantId")
        }
    }

    @Throws(IOException::class)
    private fun persist() {
        val editor = preferences.edit()
            .putString(storageKey, encodeRecords(records))
            .putInt(activeTrialKey, activeTrialNumber)
        if (!editor.commit()) {
            throw IOException("Could not save experiment state")
        }

        val content = buildString {
            append(CSV_HEADER)
            append('\n')
            records.forEach { record ->
                append(record.csvRow())
                append('\n')
            }
        }.toByteArray(Charsets.UTF_8)

        val output = csv.startWrite()
        try {
            output.write(content)
            csv.finishWrite(output)
        } catch (error: IOException) {
            csv.failWrite(output)
            throw error
        }
    }

    private data class TrialRecord(
        val participantId: String,
        val condition: Int,
        val trialNumber: Int,
        val targetObject: String,
        val trialStartTime: String,
        var recoverySuccess: Boolean = false,
        var recoverySuccessTime: String = "",
        var wrongTargetCount: Int = 0,
        var overshootCount: Int = 0,
        var outcome: String = "",
        var trialEndTime: String = ""
    ) {
        fun toJson() = JSONObject().apply {
            put("participant_id", participantId)
            put("condition", condition)
            put("trial_number", trialNumber)
            put("target_object", targetObject)
            put("trial_start_time", trialStartTime)
            put("recovery_success", recoverySuccess)
            put("recovery_success_time", recoverySuccessTime)
            put("wrong_target_count", wrongTargetCount)
            put("overshoot_count", overshootCount)
            put("outcome", outcome)
            put("trial_end_time", trialEndTime)
        }

        fun csvRow() = listOf(
            participantId,
            condition.toString(),
            trialNumber.toString(),
            targetObject,
            trialStartTime,
            recoverySuccess.toString(),
            recoverySuccessTime,
            wrongTargetCount.toString(),
            overshootCount.toString(),
            outcome,
            trialEndTime
        ).joinToString(",") { csvEscape(it) }

        companion object {
            fun fromJson(json: JSONObject) = TrialRecord(
                participantId = json.getString("participant_id"),
                condition = json.getInt("condition"),
                trialNumber = json.getInt("trial_number"),
                targetObject = json.getString("target_object"),
                trialStartTime = json.getString("trial_start_time"),
                recoverySuccess = json.getBoolean("recovery_success"),
                recoverySuccessTime = json.getString("recovery_success_time"),
                wrongTargetCount = json.getInt("wrong_target_count"),
                overshootCount = json.getInt("overshoot_count"),
                outcome = json.getString("outcome"),
                trialEndTime = json.getString("trial_end_time")
            )
        }
    }

    companion object {
        const val COMMAND_ACTION = "com.example.hans.EXPERIMENT_COMMAND"
        private const val TAG = "ExperimentLogger"
        private const val PREFERENCES_NAME = "experiment_trial_logs"
        private const val NO_ACTIVE_TRIAL = 0
        private const val CSV_HEADER =
            "participant_id,condition,trial_number,target_object,trial_start_time," +
                "recovery_success,recovery_success_time,wrong_target_count,overshoot_count," +
                "outcome,trial_end_time"

        fun forCurrentSession(context: Context): ExperimentTrialLogger? {
            val session = ExperimentSession.current(context)
            if (session.mode != ExperimentSession.Mode.EXPERIMENT) return null
            val participantId = session.participantId ?: return null
            return ExperimentTrialLogger(context.applicationContext, participantId)
        }

        internal fun activeTrialNumber(context: Context, participantId: String): Int? =
            synchronized(ExperimentSession.stateLock) {
                val preferences = context.getSharedPreferences(
                    PREFERENCES_NAME,
                    Context.MODE_PRIVATE
                )
                preferences.getInt("active_trial_$participantId", NO_ACTIVE_TRIAL)
                    .takeIf { it != NO_ACTIVE_TRIAL }
            }

        internal fun hasActiveTrial(context: Context, participantId: String): Boolean =
            synchronized(ExperimentSession.stateLock) {
                val preferences = context.getSharedPreferences(
                    PREFERENCES_NAME,
                    Context.MODE_PRIVATE
                )
                val activeTrialNumber = preferences.getInt(
                    "active_trial_$participantId",
                    NO_ACTIVE_TRIAL
                )
                activeTrialNumber != NO_ACTIVE_TRIAL ||
                    (0..2).any { condition ->
                        preferences.getInt(
                            "active_trial_${participantId}_$condition",
                            NO_ACTIVE_TRIAL
                        ) != NO_ACTIVE_TRIAL
                    }
            }

        internal fun activeTrialCondition(context: Context, participantId: String): Int? =
            synchronized(ExperimentSession.stateLock) {
                val preferences = context.getSharedPreferences(
                    PREFERENCES_NAME,
                    Context.MODE_PRIVATE
                )
                val activeTrialNumber = preferences.getInt(
                    "active_trial_$participantId",
                    NO_ACTIVE_TRIAL
                )
                if (activeTrialNumber != NO_ACTIVE_TRIAL) {
                    val records = preferences.getString("trials_$participantId", null)
                        ?.let(::decodeStoredRecords)
                    return@synchronized records?.firstOrNull {
                        it.trialNumber == activeTrialNumber
                    }?.condition
                }

                (0..2).firstOrNull { condition ->
                    preferences.getInt(
                        "active_trial_${participantId}_$condition",
                        NO_ACTIVE_TRIAL
                    ) != NO_ACTIVE_TRIAL
                }
            }

        private fun decodeStoredRecords(encoded: String): List<TrialRecord> {
            val rows = JSONArray(encoded)
            return List(rows.length()) { index ->
                TrialRecord.fromJson(rows.getJSONObject(index))
            }
        }

        internal fun formatTimestamp(epochMillis: Long): String {
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            format.timeZone = TimeZone.getTimeZone("UTC")
            return format.format(Date(epochMillis))
        }

        private fun csvEscape(value: String): String =
            "\"${value.replace("\"", "\"\"")}\""

        private fun fileSafe(value: String): String =
            value.replace(Regex("[^A-Za-z0-9_-]"), "_")
    }
}
