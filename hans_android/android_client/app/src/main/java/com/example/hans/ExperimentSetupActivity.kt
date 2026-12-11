package com.example.hans

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import java.io.IOException
import androidx.appcompat.app.AppCompatActivity

class ExperimentSetupActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_experiment_setup)

        val participantIdInput = findViewById<EditText>(R.id.inputParticipantId)

        findViewById<Button>(R.id.buttonStartExperiment).setOnClickListener {
            val participantId = participantIdInput.text.toString().trim()
            if (participantId.isEmpty()) {
                participantIdInput.error = getString(R.string.participant_id_required)
                participantIdInput.requestFocus()
                return@setOnClickListener
            }

            try {
                ExperimentSession.startExperiment(applicationContext, participantId)
            } catch (error: IOException) {
                participantIdInput.error = "Could not load experiment design."
                return@setOnClickListener
            } catch (error: IllegalArgumentException) {
                participantIdInput.error = error.message ?: "Participant is not in the experiment design."
                participantIdInput.requestFocus()
                return@setOnClickListener
            }
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }
}
