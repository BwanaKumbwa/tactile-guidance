package com.example.hans

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.RadioGroup
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.switchmaterial.SwitchMaterial

class SettingsActivity : AppCompatActivity() {
    private lateinit var bottomNav: BottomNavigationView
    private lateinit var experimentConditionCard: View
    private lateinit var conditionGroup: RadioGroup
    private lateinit var conditionStatus: TextView
    private var bindingCondition = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        experimentConditionCard = findViewById(R.id.cardExperimentCondition)
        conditionGroup = findViewById(R.id.experimentConditionGroup)
        conditionStatus = findViewById(R.id.experimentConditionStatus)
        conditionGroup.setOnCheckedChangeListener { _, checkedId ->
            if (bindingCondition) return@setOnCheckedChangeListener
            val selectedCondition = when (checkedId) {
                R.id.experimentCondition0 -> 0
                R.id.experimentCondition1 -> 1
                R.id.experimentCondition2 -> 2
                else -> return@setOnCheckedChangeListener
            }
            if (!ExperimentSession.setCondition(applicationContext, selectedCondition)) {
                Toast.makeText(this, R.string.condition_change_failed, Toast.LENGTH_SHORT).show()
            }
            refreshExperimentConditionSelector()
        }

        bottomNav = findViewById(R.id.bottomNavigation)
        bottomNav.selectedItemId = R.id.menu_setting
        bottomNav.post {
            updateBottomNavBackground(R.id.menu_setting)
        }
        bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.menu_home -> {
                    startActivity(Intent(this, BluetoothActivity::class.java))
                    finish()
                    true
                }
                R.id.menu_camera -> {
                    val intent = Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    }
                    startActivity(intent)
                    true
                }
                R.id.menu_setting -> true
                else -> false
            }
        }

        // Intensity Button -> FullIntensityActivity
        findViewById<RelativeLayout?>(R.id.button_intensity)?.setOnClickListener {
            startActivity(Intent(this, FullIntensityActivity::class.java))
        }

        // Pattern Button -> PatternActivity
        findViewById<RelativeLayout?>(R.id.button_pattern)?.setOnClickListener {
            startActivity(Intent(this, PatternActivity::class.java))
        }

        // Information Button -> InformationActivity
        findViewById<RelativeLayout?>(R.id.button_information)?.setOnClickListener {
            startActivity(Intent(this, InformationActivity::class.java))
        }

        // SharedPreferences for development options
        val settingsPrefs = getSharedPreferences("HansSettingsPrefs", Context.MODE_PRIVATE)

        // Switch 1: Save Debug Photos
        val switchSaveDebug = findViewById<SwitchMaterial?>(R.id.switchSaveDebug)
        switchSaveDebug?.isChecked = settingsPrefs.getBoolean("SAVE_DEBUG_IMAGES", false)
        switchSaveDebug?.setOnCheckedChangeListener { _, isChecked ->
            settingsPrefs.edit().putBoolean("SAVE_DEBUG_IMAGES", isChecked).apply()
        }

        // Switch 2: Phone Haptics (Hot/Cold)
        val switchPhoneVib = findViewById<SwitchMaterial?>(R.id.switchPhoneVib)
        switchPhoneVib?.isChecked = settingsPrefs.getBoolean("USE_PHONE_HAPTICS", false)
        switchPhoneVib?.setOnCheckedChangeListener { _, isChecked ->
            settingsPrefs.edit().putBoolean("USE_PHONE_HAPTICS", isChecked).apply()
        }

        // Use the verified FE51 belt motor masks for a bracelet connected via Belt.
        val switchBeltProtocol = findViewById<SwitchMaterial?>(R.id.switchBeltProtocol)
        switchBeltProtocol?.isChecked =
            settingsPrefs.getBoolean(BleManagerSingleton.USE_BELT_PROTOCOL_FOR_BRACELET, false)
        switchBeltProtocol?.setOnCheckedChangeListener { _, isChecked ->
            settingsPrefs.edit()
                .putBoolean(BleManagerSingleton.USE_BELT_PROTOCOL_FOR_BRACELET, isChecked)
                .apply()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshExperimentConditionSelector()
    }

    private fun refreshExperimentConditionSelector() {
        val session = ExperimentSession.current(this)
        if (session.mode != ExperimentSession.Mode.EXPERIMENT) {
            experimentConditionCard.visibility = View.GONE
            return
        }

        experimentConditionCard.visibility = View.VISIBLE
        val participantId = session.participantId
        val activeTrial = participantId?.let {
            ExperimentTrialLogger.activeConditionTrialNumber(this, it) != null
        } ?: false
        val expectedCondition = participantId?.let {
            val design = ExperimentDesign.load(this, it)
            ExperimentTrialLogger.expectedNextCondition(this, design)
        }
        val displayedCondition = if (activeTrial) {
            ExperimentTrialLogger.activeTrialCondition(this, participantId!!) ?: session.condition ?: 0
        } else {
            expectedCondition ?: session.condition ?: 0
        }

        bindingCondition = true
        conditionGroup.check(
            when (displayedCondition) {
                1 -> R.id.experimentCondition1
                2 -> R.id.experimentCondition2
                else -> R.id.experimentCondition0
            }
        )
        bindingCondition = false

        conditionGroup.isEnabled = !activeTrial && expectedCondition != null
        for (index in 0 until conditionGroup.childCount) {
            val child = conditionGroup.getChildAt(index)
            val childCondition = when (child.id) {
                R.id.experimentCondition0 -> 0
                R.id.experimentCondition1 -> 1
                R.id.experimentCondition2 -> 2
                else -> -1
            }
            child.isEnabled =
                !activeTrial && expectedCondition != null && childCondition == expectedCondition
        }
        conditionStatus.setText(
            if (activeTrial) {
                getString(R.string.condition_locked_during_trial)
            } else if (
                participantId != null &&
                ExperimentTrialLogger.hasPendingNote(this, participantId)
            ) {
                getString(R.string.trial_note_required)
            } else if (expectedCondition == null) {
                getString(R.string.experiment_design_complete)
            } else {
                getString(R.string.experiment_condition_order, expectedCondition)
            }
        )
    }

    private fun updateBottomNavBackground(page: Int) {
        val menuView = bottomNav.getChildAt(0) as ViewGroup
        val home = menuView.getChildAt(0)
        val camera = menuView.getChildAt(1)
        val setting = menuView.getChildAt(2)

        val rectangle = ContextCompat.getDrawable(this, R.drawable.bottom_rectangle)
        val rectangleSelected = ContextCompat.getDrawable(this, R.drawable.bottom_rectangle_selected)
        val topLeft = ContextCompat.getDrawable(this, R.drawable.bottom_top_left)
        val topLeftSelected = ContextCompat.getDrawable(this, R.drawable.bottom_top_left_selected)
        val topRight = ContextCompat.getDrawable(this, R.drawable.bottom_top_right)
        val topRightSelected = ContextCompat.getDrawable(this, R.drawable.bottom_top_right_selected)

        when (page) {
            R.id.menu_home -> {
                home.background = rectangleSelected
                camera.background = topLeft
                setting.background = rectangle
            }
            R.id.menu_camera -> {
                home.background = topRight
                camera.background = rectangleSelected
                setting.background = topLeft
            }
            R.id.menu_setting -> {
                home.background = rectangle
                camera.background = topRight
                setting.background = rectangleSelected
            }
        }
    }
}
