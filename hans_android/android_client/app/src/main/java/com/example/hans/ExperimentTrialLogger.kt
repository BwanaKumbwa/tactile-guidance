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
import java.util.UUID

class ExperimentTrialLogger private constructor(
    context: Context,
    private val design: ParticipantExperimentDesign
) {
    private val participantId = design.participantId
    private val appContext = context.applicationContext
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val storageKey = "trials_$participantId"
    private val activePlannedTrialKey = "active_planned_trial_$participantId"
    private val invalidTargetCountKey = "invalid_target_count_$participantId"
    private val progressionGenerationKey = "progression_generation_$participantId"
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
    private val records = consolidateRecords(loadRecords())
    private var activePlannedTrial = preferences.getString(activePlannedTrialKey, null)
    private var progressionGeneration = preferences.getInt(progressionGenerationKey, 0)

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
        expectedConditionTrialNumber: Int? = null,
        note: String? = null,
        noteToken: String? = null,
        expectedParticipantId: String? = null,
        onParticipantReset: () -> Unit = {}
    ): Boolean {
        synchronized(ExperimentSession.stateLock) {
            val normalized = command.trim().uppercase(Locale.ROOT)
            if (normalized == "NOTE") {
                if (note == null || noteToken == null) return false
                return saveCompletedTrialNote(note, noteToken)
            }
            if (normalized == "RESETPARTICIPANT") {
                if (!resetParticipantProgress(expectedParticipantId)) return false
                onParticipantReset()
                printParticipantStartupSummary()
                return true
            }
            if (normalized.length != 1) return false

            when (normalized[0]) {
                'S' -> if (startTrial(targetObject, eventTimestampMs)) onTrialStarted()
                'R' -> recordRecoverySuccess(eventTimestampMs, expectedTarget, expectedCondition)
                'T' -> incrementWrongTargetCount()
                'O' -> incrementOvershootCount()
                'Y' -> return endTrial(
                    "success",
                    eventTimestampMs,
                    expectedConditionTrialNumber,
                    expectedTarget,
                    expectedCondition
                )
                'N' -> return endTrial("participant_failure", eventTimestampMs)
                'F' -> return endTrial("technical_failure", eventTimestampMs)
                'C' -> closeSession()
                else -> return false
            }
            return true
        }
    }

    data class TargetAcceptance(
        val accepted: Boolean,
        val message: String,
        val clearRejectedTarget: Boolean = false,
        val trial: PlannedExperimentTrial? = null,
    )

    @Throws(IOException::class)
    fun acceptTarget(targetObject: String, eventTimestampMs: Long): TargetAcceptance =
        synchronized(ExperimentSession.stateLock) {
            if (activeRecord() != null || pendingNoteRecord() != null) {
                val message = if (pendingNoteRecord() != null) {
                    "Save the note for the completed trial before starting another trial."
                } else {
                    "A trial is already active."
                }
                return@synchronized TargetAcceptance(false, message)
            }
            if (!targetObject.equals("banana", ignoreCase = true)) {
                val count = preferences.getInt(invalidTargetCountKey, 0) + 1
                if (!preferences.edit().putInt(invalidTargetCountKey, count).commit()) {
                    throw IOException("Could not save invalid target request count")
                }
                Log.w(
                    TAG,
                    "INVALID TARGET ACCEPTED: $targetObject; count=$count. " +
                        "Expected banana; no trial started."
                )
                return@synchronized TargetAcceptance(
                    false,
                    "This trial's target is banana. I accepted $targetObject by mistake, " +
                        "so I cleared it. Please request banana again.",
                    clearRejectedTarget = true
                )
            }

            val plannedTrial = nextTrialSlot()
                ?: return@synchronized TargetAcceptance(
                    false,
                    "All planned trials are complete.",
                    clearRejectedTarget = true
                )
            val selectedCondition = ExperimentSession.current(appContext).condition
            if (selectedCondition != plannedTrial.condition) {
                val warning = "Wrong condition selected. Participant $participantId must run " +
                    "Condition ${plannedTrial.condition} next."
                Log.e(TAG, warning)
                return@synchronized TargetAcceptance(
                    false,
                    warning,
                    clearRejectedTarget = true
                )
            }

            val started = startTrial(
                targetObject = targetObject,
                eventTimestampMs = eventTimestampMs,
                plannedTrial = plannedTrial,
                invalidTargetCount = preferences.getInt(invalidTargetCountKey, 0)
            )
            if (!started) {
                return@synchronized TargetAcceptance(
                    false,
                    "Could not start the planned trial.",
                    clearRejectedTarget = true
                )
            }
            if (!preferences.edit().remove(invalidTargetCountKey).commit()) {
                throw IOException("Trial started but invalid target count could not be cleared")
            }
            Log.i(TAG, "Target accepted: $targetObject")
            TargetAcceptance(
                accepted = true,
                message = "",
                trial = plannedTrial
            )
        }

    @Throws(IOException::class)
    fun recordAutomaticRecoverySuccess(
        eventTimestampMs: Long,
        targetObject: String,
        condition: Int,
        conditionTrialNumber: Int
    ): Boolean = synchronized(ExperimentSession.stateLock) {
        if (condition !in setOf(1, 2)) return@synchronized false
        recordRecoverySuccess(
            eventTimestampMs = eventTimestampMs,
            expectedTarget = targetObject,
            expectedCondition = condition,
            expectedConditionTrialNumber = conditionTrialNumber
        )
    }

    private fun startTrial(targetObject: String, eventTimestampMs: Long): Boolean {
        if (!targetObject.equals("banana", ignoreCase = true)) {
            Log.w(TAG, "Manual S ignored: the active target must be banana.")
            return false
        }
        val plannedTrial = nextTrialSlot() ?: run {
            Log.w(TAG, "Manual S ignored: no planned trial remains.")
            return false
        }
        if (ExperimentSession.current(appContext).condition != plannedTrial.condition) {
            Log.w(TAG, "Manual S ignored: the participant's next planned condition is ${plannedTrial.condition}.")
            return false
        }
        val started = startTrial(
            targetObject,
            eventTimestampMs,
            plannedTrial,
            preferences.getInt(invalidTargetCountKey, 0)
        )
        if (started && !preferences.edit().remove(invalidTargetCountKey).commit()) {
            throw IOException("Trial started but invalid target count could not be cleared")
        }
        return started
    }

    private fun startTrial(
        targetObject: String,
        eventTimestampMs: Long,
        plannedTrial: PlannedExperimentTrial,
        invalidTargetCount: Int
    ): Boolean {
        if (activeRecord() != null || pendingNoteRecord() != null) {
            Log.w(TAG, "A trial is already active")
            return false
        }

        val record = TrialRecord(
            participantId = participantId,
            condition = plannedTrial.condition,
            conditionTrialNumber = plannedTrial.conditionTrialNumber,
            targetPosition = plannedTrial.targetPosition,
            similarObject = plannedTrial.similarObject.orEmpty(),
            guidanceSide = plannedTrial.guidanceSide.orEmpty(),
            acceptedTargetObject = targetObject,
            invalidTargetRequestCount = invalidTargetCount,
            trialStartTime = formatTimestamp(eventTimestampMs),
            progressionGeneration = progressionGeneration
        )
        records.add(record)
        activePlannedTrial = plannedTrialKey(record.condition, record.conditionTrialNumber)
        persist()
        Log.i(TAG, "TRIAL STARTED: ${record.trialStartTime}")
        Log.i(TAG, "Target accepted: ${record.acceptedTargetObject}")
        return true
    }

    private fun nextTrialSlot(): PlannedExperimentTrial? {
        if (pendingNoteRecord() != null) return null
        return ExperimentDesign.nextTrial(
            design,
            records.asSequence()
                .filter { it.progressionGeneration == progressionGeneration }
                .map {
                    TrialProgress(
                        condition = it.condition,
                        conditionTrialNumber = it.conditionTrialNumber,
                        outcome = it.outcome
                    )
                }
                .toList()
        )
    }

    private fun String.toReadablePosition(): String = when (this) {
        "L" -> "LEFT"
        "R" -> "RIGHT"
        "B" -> "BACK"
        else -> this
    }

    private fun String.toReadableSide(): String = when (this) {
        "L" -> "LEFT"
        "R" -> "RIGHT"
        else -> this
    }

    private fun recordRecoverySuccess(
        eventTimestampMs: Long,
        expectedTarget: String?,
        expectedCondition: Int?,
        expectedConditionTrialNumber: Int? = null
    ): Boolean {
        val record = activeRecord()
        if (record == null) {
            commandWithoutTrial('R')
            return false
        }
        if (record.condition !in setOf(1, 2)) {
            Log.w(TAG, "Recovery success ignored for Condition ${record.condition}")
            return false
        }
        if (expectedConditionTrialNumber != null &&
            record.conditionTrialNumber != expectedConditionTrialNumber
        ) return false
        if (expectedTarget != null &&
            !record.acceptedTargetObject.equals(expectedTarget, ignoreCase = true)
        ) {
            return false
        }
        if (expectedCondition != null && record.condition != expectedCondition) return false
        if (record.recoverySuccess) return true
        record.recoverySuccess = true
        record.recoverySuccessTime = formatTimestamp(eventTimestampMs)
        persist()
        Log.i(TAG, "RECOVERY SUCCESS: ${record.recoverySuccessTime}")
        Log.i(TAG, "First ${record.acceptedTargetObject} detection")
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
        expectedConditionTrialNumber: Int? = null,
        expectedTarget: String? = null,
        expectedCondition: Int? = null
    ): Boolean {
        val record = activeRecord() ?: run {
            commandWithoutTrial(outcome.first())
            return false
        }
        if (record.outcome.isNotBlank()) {
            Log.w(TAG, "Command ${outcome.first()} ignored: trial has already ended")
            return false
        }
        if (expectedConditionTrialNumber != null &&
            record.conditionTrialNumber != expectedConditionTrialNumber
        ) {
            Log.w(TAG, "Command ${outcome.first()} ignored: active trial changed")
            return false
        }
        if (expectedCondition != null && record.condition != expectedCondition) {
            Log.w(TAG, "Command ${outcome.first()} ignored: active condition changed")
            return false
        }
        if (expectedTarget != null &&
            !record.acceptedTargetObject.equals(expectedTarget, ignoreCase = true)
        ) {
            Log.w(TAG, "Command ${outcome.first()} ignored: target does not match active trial")
            return false
        }
        record.outcome = outcome
        record.trialEndTime = formatTimestamp(eventTimestampMs)
        record.notesPending = true
        record.noteToken = UUID.randomUUID().toString()
        activePlannedTrial = null
        persist()
        Log.i(TAG, "TRIAL ENDED: ${record.trialEndTime}")
        Log.i(TAG, "Outcome: $outcome")
        Log.i(
            TAG,
            "NOTES PENDING: condition=${record.condition}, " +
                "condition_trial_number=${record.conditionTrialNumber}"
        )
        Log.i(TAG, "Trial completed. Add an optional note using the experiment PowerShell terminal.")
        if (outcome == "success") {
            Log.i(TAG, "Use \"notes\" in PowerShell to add an optional note for the completed trial.")
        }
        return true
    }

    @Throws(IOException::class)
    private fun saveCompletedTrialNote(note: String, noteToken: String): Boolean {
        val record = pendingNoteRecord()
        if (record == null || record.noteToken != noteToken) {
            Log.w(TAG, "Note rejected: no matching completed trial is waiting for a note")
            return false
        }
        record.notes = note
        record.notesPending = false
        record.noteToken = ""
        persist()
        Log.i(
            TAG,
            "NOTE SAVED: condition=${record.condition}, " +
                "condition_trial_number=${record.conditionTrialNumber}"
        )
        val nextCondition = nextTrialSlot()?.condition
        ExperimentSession.updateConditionFromPlan(
            appContext,
            nextCondition ?: record.condition
        )
        printNextTrialSummary()
        return true
    }

    fun pendingNoteToken(): String? = synchronized(ExperimentSession.stateLock) {
        pendingNoteRecord()?.noteToken?.takeIf { it.isNotBlank() }
    }

    fun pendingNoteOutcome(): String? = synchronized(ExperimentSession.stateLock) {
        pendingNoteRecord()?.outcome?.takeIf { it.isNotBlank() }
    }

    fun printNextTrialSummary() = synchronized(ExperimentSession.stateLock) {
        refreshProgressionState()
        if (pendingNoteRecord() != null) {
            Log.i(TAG, "Notes for completed trial are required before the next trial can start.")
            return@synchronized
        }
        val trial = nextTrialSlot()
        if (trial == null) {
            Log.i(TAG, "ALL PLANNED TRIALS COMPLETE for Participant $participantId")
            return@synchronized
        }

        Log.i(TAG, "NEXT TRIAL")
        Log.i(TAG, "Participant: $participantId")
        Log.i(TAG, "Condition: ${trial.condition}")
        Log.i(
            TAG,
            "Condition trial: ${trial.conditionTrialNumber} / " +
                design.trialsByCondition.getValue(trial.condition).size
        )
        Log.i(TAG, "Target: ${trial.targetObject}")
        Log.i(TAG, "Target position: ${trial.targetPosition.toReadablePosition()}")
        if (trial.condition == 2) {
            Log.i(TAG, "Similar object: ${trial.similarObject}")
            Log.i(TAG, "Guidance side: ${trial.guidanceSide?.toReadableSide()}")
        }
        Log.i(TAG, "READY — arrange objects and let participant request ${trial.targetObject}")
    }

    fun printParticipantStartupSummary() = synchronized(ExperimentSession.stateLock) {
        refreshProgressionState()
        val expectedCondition = expectedNextCondition(appContext, design)
        Log.i(TAG, "PARTICIPANT LOADED: $participantId")
        Log.i(TAG, "CONDITION ORDER: ${design.conditionOrder.joinToString(" -> ")}")
        Log.i(TAG, "EXPECTED CONDITION: ${expectedCondition ?: "NONE"}")
        printNextTrialSummary()
    }

    @Throws(IOException::class)
    private fun resetParticipantProgress(expectedParticipantId: String?): Boolean {
        refreshProgressionState()
        val session = ExperimentSession.current(appContext)
        if (session.mode != ExperimentSession.Mode.EXPERIMENT ||
            session.participantId != participantId ||
            expectedParticipantId != participantId
        ) {
            Log.e(
                TAG,
                "Participant reset refused: confirmation does not match the current participant"
            )
            return false
        }

        records.filter { it.notesPending }.forEach {
            it.notesPending = false
            it.noteToken = ""
        }
        activePlannedTrial = null
        progressionGeneration++
        val firstCondition = design.conditionOrder.first()
        persist(clearInvalidTargetCount = true)
        ExperimentSession.updateConditionFromPlan(appContext, firstCondition)
        Log.i(TAG, "PARTICIPANT RESET: $participantId")
        return true
    }

    private fun closeSession() {
        persist()
        Log.i(TAG, "Experiment session saved and closed")
    }

    private fun commandWithoutTrial(command: Char) {
        Log.w(TAG, "Command $command ignored: no active trial")
    }

    private fun activeRecord(): TrialRecord? {
        refreshProgressionState()
        return activePlannedTrial?.let { activeKey ->
            records.lastOrNull {
                it.progressionGeneration == progressionGeneration &&
                    plannedTrialKey(it.condition, it.conditionTrialNumber) == activeKey &&
                    it.outcome.isBlank()
            }
        }
    }

    private fun pendingNoteRecord(): TrialRecord? {
        refreshProgressionState()
        return records.lastOrNull {
            it.progressionGeneration == progressionGeneration && it.notesPending
        }
    }

    private fun refreshProgressionState() {
        val storedGeneration = preferences.getInt(progressionGenerationKey, 0)
        if (storedGeneration == progressionGeneration) return

        records.clear()
        records.addAll(consolidateRecords(loadRecords()))
        progressionGeneration = storedGeneration
        activePlannedTrial = preferences.getString(activePlannedTrialKey, null)
    }

    private fun plannedTrialKey(condition: Int, conditionTrialNumber: Int): String =
        "$condition:$conditionTrialNumber"

    private fun loadRecords(): MutableList<TrialRecord> {
        preferences.getString(storageKey, null)?.let { encoded ->
            val storedRecords = decodeRecords(encoded)
            migrateActiveTrialIdentity(encoded)
            return storedRecords
        }

        val legacyRecords = (0..2).flatMap { condition ->
            val encoded = preferences.getString("trials_${participantId}_$condition", null)
                ?: return@flatMap emptyList()
            decodeRecords(encoded)
        }
        if (legacyRecords.isEmpty()) return mutableListOf()

        val orderedRecords = legacyRecords.sortedWith(
            compareBy<TrialRecord>(
                { it.trialStartTime },
                { it.condition },
                { it.conditionTrialNumber }
            )
        )
        val conditionTrialCounts = mutableMapOf<Int, Int>()
        val migratedRecords = orderedRecords.map { record ->
            val conditionTrialNumber = record.conditionTrialNumber.takeIf { it > 0 }
                ?: ((conditionTrialCounts[record.condition] ?: 0) + 1)
            conditionTrialCounts[record.condition] = conditionTrialNumber
            val plannedTrial = design.trial(record.condition, conditionTrialNumber)
            record.copy(
                conditionTrialNumber = conditionTrialNumber,
                targetPosition = plannedTrial?.targetPosition.orEmpty(),
                similarObject = plannedTrial?.similarObject.orEmpty(),
                guidanceSide = plannedTrial?.guidanceSide.orEmpty(),
                acceptedTargetObject = record.acceptedTargetObject.takeUnless {
                    it.isBlank()
                } ?: record.acceptedTargetObject
            )
        }.toMutableList()
        val activeLegacyTrial = (0..2).mapNotNull { condition ->
            val trialNumber = preferences.getInt(
                "active_trial_${participantId}_$condition",
                NO_ACTIVE_TRIAL
            )
            orderedRecords.firstOrNull {
                it.condition == condition &&
                    (it.conditionTrialNumber == trialNumber ||
                        orderedRecords.indexOf(it) + 1 == trialNumber)
            }
        }.maxByOrNull { it.trialStartTime }

        cleanupLegacyCsvs = true
        val editor = preferences.edit()
            .putString(storageKey, encodeRecords(migratedRecords))
            .putString(
                activePlannedTrialKey,
                activeLegacyTrial?.let {
                    plannedTrialKey(it.condition, it.conditionTrialNumber)
                }
            )
            .putBoolean(legacyCleanupKey, true)
        (0..2).forEach { condition ->
            editor.putInt("active_trial_${participantId}_$condition", NO_ACTIVE_TRIAL)
        }
        if (!editor.commit()) {
            throw IllegalStateException("Could not migrate experiment trial records")
        }
        return migratedRecords
    }

    private fun migrateActiveTrialIdentity(encoded: String) {
        if (preferences.getString(activePlannedTrialKey, null) != null) return
        val oldActiveSessionNumber = preferences.getInt(
            "active_trial_$participantId",
            NO_ACTIVE_TRIAL
        )
        if (oldActiveSessionNumber == NO_ACTIVE_TRIAL) return

        val rows = JSONArray(encoded)
        val activeRow = (0 until rows.length())
            .map { rows.getJSONObject(it) }
            .firstOrNull {
                it.optInt("session_trial_number", NO_ACTIVE_TRIAL) == oldActiveSessionNumber
            }
        val activeIdentity = activeRow?.let {
            plannedTrialKey(
                it.getInt("condition"),
                it.optInt("condition_trial_number", it.optInt("trial_number", 1))
            )
        }
        val editor = preferences.edit().remove("active_trial_$participantId")
        if (activeIdentity == null) {
            Log.w(TAG, "Discarding stale active-trial state for participant $participantId")
            editor.remove(activePlannedTrialKey)
        } else {
            editor.putString(activePlannedTrialKey, activeIdentity)
        }
        if (!editor.commit()) {
            throw IllegalStateException("Could not migrate active trial state")
        }
    }

    private fun decodeRecords(encoded: String): MutableList<TrialRecord> {
        val rows = JSONArray(encoded)
        return MutableList(rows.length()) { index ->
            TrialRecord.fromJson(rows.getJSONObject(index))
        }
    }

    private fun consolidateRecords(trialRecords: List<TrialRecord>): MutableList<TrialRecord> {
        val consolidated = linkedMapOf<String, TrialRecord>()
        trialRecords.forEach { record ->
            val key =
                "${record.progressionGeneration}:${plannedTrialKey(record.condition, record.conditionTrialNumber)}"
            val existing = consolidated[key]
            if (existing == null) {
                consolidated[key] = record
            } else {
                existing.recoverySuccessTime = listOf(
                    existing.recoverySuccessTime,
                    record.recoverySuccessTime
                ).filter { it.isNotBlank() }.minOrNull().orEmpty()
                existing.recoverySuccess = existing.recoverySuccess || record.recoverySuccess
                existing.wrongTargetCount += record.wrongTargetCount
                existing.overshootCount += record.overshootCount
                existing.invalidTargetRequestCount += record.invalidTargetRequestCount
                existing.outcome = record.outcome
                existing.trialEndTime = record.trialEndTime
                if (record.notes.isNotEmpty()) existing.notes = record.notes
                existing.notesPending = record.notesPending
                existing.noteToken = record.noteToken
            }
        }
        return consolidated.values.toMutableList()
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
    private fun persist(clearInvalidTargetCount: Boolean = false) {
        val editor = preferences.edit()
            .putString(storageKey, encodeRecords(records))
            .putInt(progressionGenerationKey, progressionGeneration)
        if (activePlannedTrial == null) {
            editor.remove(activePlannedTrialKey)
        } else {
            editor.putString(activePlannedTrialKey, activePlannedTrial)
        }
        if (clearInvalidTargetCount) editor.remove(invalidTargetCountKey)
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
        val conditionTrialNumber: Int,
        val targetPosition: String,
        val similarObject: String,
        val guidanceSide: String,
        val acceptedTargetObject: String,
        var invalidTargetRequestCount: Int,
        val trialStartTime: String,
        var recoverySuccess: Boolean = false,
        var recoverySuccessTime: String = "",
        var wrongTargetCount: Int = 0,
        var overshootCount: Int = 0,
        var outcome: String = "",
        var trialEndTime: String = "",
        var notes: String = "",
        var notesPending: Boolean = false,
        var noteToken: String = "",
        val progressionGeneration: Int = 0
    ) {
        fun toJson() = JSONObject().apply {
            put("participant_id", participantId)
            put("condition", condition)
            put("condition_trial_number", conditionTrialNumber)
            put("target_position", targetPosition)
            put("similar_object", similarObject)
            put("guidance_side", guidanceSide)
            put("accepted_target_object", acceptedTargetObject)
            put("invalid_target_request_count", invalidTargetRequestCount)
            put("trial_start_time", trialStartTime)
            put("recovery_success", recoverySuccess)
            put("recovery_success_time", recoverySuccessTime)
            put("wrong_target_count", wrongTargetCount)
            put("overshoot_count", overshootCount)
            put("outcome", outcome)
            put("trial_end_time", trialEndTime)
            put("notes", notes)
            put("notes_pending", notesPending)
            put("note_token", noteToken)
            put("progression_generation", progressionGeneration)
        }

        fun csvRow() = listOf(
            participantId,
            condition.toString(),
            conditionTrialNumber.toString(),
            targetPosition,
            similarObject,
            guidanceSide,
            acceptedTargetObject,
            invalidTargetRequestCount.toString(),
            trialStartTime,
            recoverySuccess.toString(),
            recoverySuccessTime,
            wrongTargetCount.toString(),
            overshootCount.toString(),
            outcome,
            trialEndTime,
            notes
        ).joinToString(",") { csvEscape(it) }

        companion object {
            fun fromJson(json: JSONObject) = TrialRecord(
                participantId = json.getString("participant_id"),
                condition = json.getInt("condition"),
                conditionTrialNumber = json.optInt("condition_trial_number", json.optInt("trial_number", 1)),
                targetPosition = json.optString("target_position"),
                similarObject = json.optString("similar_object"),
                guidanceSide = json.optString("guidance_side"),
                acceptedTargetObject = json.optString(
                    "accepted_target_object",
                    json.optString("target_object", "NA")
                ),
                invalidTargetRequestCount = json.optInt("invalid_target_request_count", 0),
                trialStartTime = json.getString("trial_start_time"),
                recoverySuccess = json.getBoolean("recovery_success"),
                recoverySuccessTime = json.getString("recovery_success_time"),
                wrongTargetCount = json.getInt("wrong_target_count"),
                overshootCount = json.getInt("overshoot_count"),
                outcome = json.getString("outcome"),
                trialEndTime = json.getString("trial_end_time"),
                notes = json.optString("notes", ""),
                notesPending = json.optBoolean("notes_pending", false),
                noteToken = json.optString("note_token", ""),
                progressionGeneration = json.optInt("progression_generation", 0)
            )
        }
    }

    companion object {
        const val COMMAND_ACTION = "com.example.hans.EXPERIMENT_COMMAND"
        private const val TAG = "ExperimentLogger"
        private const val PREFERENCES_NAME = "experiment_trial_logs"
        private const val NO_ACTIVE_TRIAL = 0
        private const val CSV_HEADER =
            "participant_id,condition,condition_trial_number,target_position,similar_object," +
                "guidance_side,accepted_target_object," +
                "invalid_target_request_count,trial_start_time,recovery_success," +
                "recovery_success_time,wrong_target_count,overshoot_count,outcome,trial_end_time,notes"

        fun forCurrentSession(context: Context): ExperimentTrialLogger? {
            val session = ExperimentSession.current(context)
            if (session.mode != ExperimentSession.Mode.EXPERIMENT) return null
            val participantId = session.participantId ?: return null
            val design = ExperimentDesign.load(context, participantId)
            return ExperimentTrialLogger(context.applicationContext, design)
        }

        internal fun activeConditionTrialNumber(context: Context, participantId: String): Int? =
            synchronized(ExperimentSession.stateLock) {
                val preferences = context.getSharedPreferences(
                    PREFERENCES_NAME,
                    Context.MODE_PRIVATE
                )
                val activeKey = preferences.getString(
                    "active_planned_trial_$participantId",
                    null
                ) ?: return@synchronized null
                activeKey.substringAfter(':').toIntOrNull()
            }

        internal fun hasActiveTrial(context: Context, participantId: String): Boolean =
            synchronized(ExperimentSession.stateLock) {
                val preferences = context.getSharedPreferences(
                    PREFERENCES_NAME,
                    Context.MODE_PRIVATE
                )
                preferences.getString("active_planned_trial_$participantId", null) != null ||
                    (0..2).any { condition ->
                        preferences.getInt(
                            "active_trial_${participantId}_$condition",
                            NO_ACTIVE_TRIAL
                        ) != NO_ACTIVE_TRIAL
                    }
            }

        internal fun hasPendingNote(context: Context, participantId: String): Boolean =
            synchronized(ExperimentSession.stateLock) {
                val preferences = context.getSharedPreferences(
                    PREFERENCES_NAME,
                    Context.MODE_PRIVATE
                )
                val encoded = preferences.getString("trials_$participantId", null)
                    ?: return@synchronized false
                val progressionGeneration = preferences.getInt(
                    "progression_generation_$participantId",
                    0
                )
                decodeStoredRecords(encoded).any {
                    it.progressionGeneration == progressionGeneration && it.notesPending
                }
            }

        internal fun activeTrialCondition(context: Context, participantId: String): Int? =
            synchronized(ExperimentSession.stateLock) {
                val preferences = context.getSharedPreferences(
                    PREFERENCES_NAME,
                    Context.MODE_PRIVATE
                )
                preferences.getString("active_planned_trial_$participantId", null)
                    ?.substringBefore(':')?.toIntOrNull()?.let { return@synchronized it }

                (0..2).firstOrNull { condition ->
                    preferences.getInt(
                        "active_trial_${participantId}_$condition",
                        NO_ACTIVE_TRIAL
                    ) != NO_ACTIVE_TRIAL
                }
            }

        internal fun expectedNextCondition(
            context: Context,
            design: ParticipantExperimentDesign
        ): Int? = synchronized(ExperimentSession.stateLock) {
            val preferences = context.getSharedPreferences(
                PREFERENCES_NAME,
                Context.MODE_PRIVATE
            )
            val activeKey = preferences.getString(
                "active_planned_trial_${design.participantId}",
                null
            )
            val records = preferences.getString("trials_${design.participantId}", null)
                ?.let(::decodeStoredRecords).orEmpty()
            val progressionGeneration = preferences.getInt(
                "progression_generation_${design.participantId}",
                0
            )
            if (records.any {
                    it.progressionGeneration == progressionGeneration && it.notesPending
                }
            ) return@synchronized null
            if (activeKey != null) {
                return@synchronized activeKey.substringBefore(':').toIntOrNull()
            }

            ExperimentDesign.nextTrial(
                design,
                records.filter { it.progressionGeneration == progressionGeneration }.map {
                    TrialProgress(
                        condition = it.condition,
                        conditionTrialNumber = it.conditionTrialNumber,
                        outcome = it.outcome
                    )
                }
            )?.condition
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
