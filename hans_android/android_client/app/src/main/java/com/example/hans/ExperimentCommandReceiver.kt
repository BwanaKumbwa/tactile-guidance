package com.example.hans

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.IOException

class ExperimentCommandReceiver(
    private val logger: ExperimentTrialLogger,
    private val targetObject: () -> String,
    private val onClose: () -> Unit,
    private val onTrialStarted: () -> Unit = {},
    private val onParticipantReset: () -> Unit = {},
    private val onTrialEnded: (String) -> Unit = {}
) : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val command = intent.getStringExtra(EXTRA_COMMAND)
        if (command.isNullOrBlank()) {
            Log.w(TAG, "Experiment command ignored: missing command extra")
            setResultCode(RESULT_REJECTED)
            setResultData("MISSING_COMMAND")
            return
        }

        try {
            val accepted = logger.handleCommand(
                command = command,
                targetObject = targetObject(),
                onTrialStarted = onTrialStarted,
                expectedParticipantId =
                    intent.getStringExtra(EXTRA_PARTICIPANT_ID),
                onParticipantReset = onParticipantReset,
                onTrialEnded = onTrialEnded
            )
            if (!accepted) {
                Log.w(TAG, "Experiment command rejected: $command")
                setResultCode(RESULT_REJECTED)
                setResultData("REJECTED:$command")
            } else if (command.trim().equals("C", ignoreCase = true)) {
                onClose()
                setAcceptedResult("COMMAND_ACCEPTED")
            } else if (command.trim().equals("RESETPARTICIPANT", ignoreCase = true)) {
                setAcceptedResult("PARTICIPANT_RESET")
            } else if (command.trim().uppercase() in listOf("Y", "N", "F")) {
                val outcome = when (command.trim().uppercase()) {
                    "Y" -> "success"
                    "N" -> "participant_failure"
                    else -> "technical_failure"
                }
                setAcceptedResult("TRIAL_ENDED:$outcome")
            } else {
                setAcceptedResult("COMMAND_ACCEPTED")
            }
        } catch (error: IOException) {
            Log.e(TAG, "Could not save experiment log", error)
            setResultCode(RESULT_REJECTED)
            setResultData("SAVE_FAILED")
        }
    }

    private fun setAcceptedResult(data: String) {
        setResultCode(RESULT_ACCEPTED)
        setResultData(data)
    }

    companion object {
        const val EXTRA_COMMAND = "command"
        const val EXTRA_PARTICIPANT_ID = "participant_id"
        private const val RESULT_REJECTED = 0
        private const val RESULT_ACCEPTED = 1
        private const val TAG = "ExperimentLogger"
    }
}
