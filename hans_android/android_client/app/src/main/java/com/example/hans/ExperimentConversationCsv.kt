package com.example.hans

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

class ExperimentConversationCsv private constructor(
    context: Context,
    private val participantId: String
) {
    data class Entry(
        val timestamp: String,
        val participantId: String,
        val trialNumber: String,
        val condition: String,
        val speaker: String,
        val text: String
    ) {
        fun csvRow(): String = listOf(
            timestamp,
            participantId,
            trialNumber,
            condition,
            speaker,
            text
        ).joinToString(",") { csvEscape(it) }
    }

    private val appContext = context.applicationContext
    private val csv = AtomicFile(
        File(
            File(appContext.filesDir, LOG_DIRECTORY),
            "participant_${fileSafe(participantId)}_conversation.csv"
        )
    )

    fun captureEntry(
        speaker: String,
        text: String,
        epochMillis: Long,
        trialNumberOverride: String? = null
    ): Entry? {
        val session = ExperimentSession.current(appContext)
        if (session.mode != ExperimentSession.Mode.EXPERIMENT ||
            session.participantId != participantId
        ) {
            return null
        }

        return Entry(
            timestamp = ExperimentTrialLogger.formatTimestamp(epochMillis),
            participantId = participantId,
            trialNumber = trialNumberOverride
                ?: ExperimentTrialLogger.activeConditionTrialNumber(appContext, participantId)
                    ?.toString()
                ?: "NA",
            condition = session.condition?.toString() ?: "NA",
            speaker = speaker,
            text = text
        )
    }

    @Throws(IOException::class)
    fun append(entry: Entry) {
        require(entry.participantId == participantId)
        synchronized(FILE_LOCK) {
            val logDirectory = csv.baseFile.parentFile
                ?: throw IOException("Conversation log directory is unavailable")
            if (!logDirectory.exists() && !logDirectory.mkdirs()) {
                throw IOException("Could not create conversation log directory")
            }

            val previousContent = if (csv.baseFile.exists()) {
                csv.readFully()
            } else byteArrayOf()
            val output = csv.startWrite()
            try {
                if (previousContent.isEmpty()) {
                    output.write("$CSV_HEADER\n".toByteArray(StandardCharsets.UTF_8))
                } else {
                    output.write(previousContent)
                }
                if (previousContent.isNotEmpty() && previousContent.last() != '\n'.code.toByte()) {
                    output.write('\n'.code)
                }
                output.write(entry.csvRow().toByteArray(StandardCharsets.UTF_8))
                output.write('\n'.code)
                csv.finishWrite(output)
            } catch (error: IOException) {
                csv.failWrite(output)
                throw error
            }
        }
    }

    companion object {
        private const val LOG_DIRECTORY = "experiment_logs"
        private const val CSV_HEADER =
            "timestamp,participant_id,trial_number,condition,speaker,text"
        private val FILE_LOCK = Any()

        fun forCurrentSession(context: Context): ExperimentConversationCsv? {
            val session = ExperimentSession.current(context)
            if (session.mode != ExperimentSession.Mode.EXPERIMENT) return null
            val participantId = session.participantId ?: return null
            return ExperimentConversationCsv(context.applicationContext, participantId)
        }

        internal fun csvEscape(value: String): String =
            "\"${value.replace("\"", "\"\"")}\""

        private fun fileSafe(value: String): String =
            value.replace(Regex("[^A-Za-z0-9_-]"), "_")
    }
}
