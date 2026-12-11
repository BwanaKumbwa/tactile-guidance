# Newest updates

This page summarizes the Android experiment setup, trial logging, and experimenter terminal controls on the `feat/phone_auditory_recovery` branch.

## Files added

| File | Purpose |
|---|---|
| [experiment-controls.ps1](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/experiment-controls.ps1 "experiment-controls.ps1") | Defines the short PowerShell commands `s`, `r`, `t`, `o`, `y`, `n`, `f`, `c`, `notes`, `resetparticipant`, `log`, `exportlog`, and `clearlog`. Y/N/F confirm trial completion, query the current pending-note token, and prompt for the note in PowerShell; `notes` does the same for automatic Y. File commands use the current Experiment participant ID from app-private session preferences to print, export, or explicitly confirm deletion of both participant CSVs. The helper reuses its ADB discovery, defaults to the ARCore app package, and supports overriding it with `HANS_PACKAGE`. |
| [ExperimentSession.kt](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/java/com/example/hans/ExperimentSession.kt "ExperimentSession.kt") | Stores the selected app mode, fixed Participant ID, and current Condition in app-private `SharedPreferences`. New Experiment sessions start in Condition 0; changing the condition does not alter the Participant ID and is rejected during an active trial. |
| [ModeSelectionActivity.kt](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/java/com/example/hans/ModeSelectionActivity.kt "ModeSelectionActivity.kt") | Shows the initial **Experiment** and **Usage** choices. Usage opens the existing app directly; Experiment opens setup. |
| [activity_mode_selection.xml](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/res/layout/activity_mode_selection.xml "activity_mode_selection.xml") | Defines the mode-selection screen layout. |
| [ExperimentSetupActivity.kt](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/java/com/example/hans/ExperimentSetupActivity.kt "ExperimentSetupActivity.kt") | Validates the Participant ID, starts the experiment in Condition 0, and opens the existing main app. |
| [activity_experiment_setup.xml](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/res/layout/activity_experiment_setup.xml "activity_experiment_setup.xml") | Defines the experiment setup form with Participant ID only and **Start Experiment**. |
| [ExperimentTrialLogger.kt](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/java/com/example/hans/ExperimentTrialLogger.kt "ExperimentTrialLogger.kt") | Records each predefined trial by participant, condition, and condition-trial number. A trial starts only after a valid banana target request in the active Experiment session. Y/N/F end the trial; its pending-note token remains valid across logger recreation and progression queries until the note is saved or `resetparticipant` clears it. Per-participant state revisions keep independent logger instances synchronized. It writes one participant CSV and migrates existing condition-specific records. |
| [ExperimentSessionTrialTest.kt](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/androidTest/java/com/example/hans/ExperimentSessionTrialTest.kt "ExperimentSessionTrialTest.kt") | Instrumented tests verify Condition 0 defaults, blocking condition changes during a trial, per-trial condition capture, participant-wide numbering, migration of old per-condition records, participant-ID retention, and no logger in Usage mode. |
| [ExperimentCommandReceiver.kt](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/java/com/example/hans/ExperimentCommandReceiver.kt "ExperimentCommandReceiver.kt") | Receives the ADB broadcasts, passes commands to the logger, returns command acknowledgements to PowerShell, and closes the app for `c`. |
| [ExperimentCommandControls.kt](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/java/com/example/hans/ExperimentCommandControls.kt "ExperimentCommandControls.kt") | Registers the command receiver only for an active Experiment session and prints the ADB command format in Logcat. |

## Existing files updated

| File | Update |
|---|---|
| [AndroidManifest.xml](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/AndroidManifest.xml "AndroidManifest.xml") | Makes mode selection the launcher and registers the setup screen and existing main activity. |
| [SettingsActivity.kt](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/java/com/example/hans/SettingsActivity.kt "SettingsActivity.kt") | Shows the condition selector only during Experiment mode, reflects the current condition, and prevents changing it while a trial is active. |
| [activity_settings.xml](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/res/layout/activity_settings.xml "activity_settings.xml") | Adds the Experiment-only Condition 0/1/2 selector to the existing Settings screen before the Intensity card. |
| [strings.xml](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/main/res/values/strings.xml "strings.xml") | Adds labels and validation messages for experiment setup and the Settings condition selector. |
| [withArcore MainActivity.kt](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/withArcore/kotlin/com/example/hans/MainActivity.kt "withArcore MainActivity.kt") | Starts and stops experiment-command listening with the activity lifecycle and supplies the current tracked target to trial logging. |
| [noArcore MainActivity.kt](https://github.com/BwanaKumbwa/tactile-guidance/blob/feat/phone_auditory_recovery/hans_android/android_client/app/src/noArcore/kotlin/com/example/hans/MainActivity.kt "noArcore MainActivity.kt") | Starts and stops experiment-command listening with the activity lifecycle. |

## Running the experiment controls

In Android Studio's PowerShell terminal, from the repository root, dot-source the helper:

```powershell
. .\hans_android\android_client\experiment-controls.ps1
```

With the app running in Experiment mode, type any command below in the loaded PowerShell terminal. Commands are case-insensitive.

| Command | Action |
|---|---|
| `S` / `s` | Start a trial, reset its recovery and event counts, and record `trial_start_time`. |
| `R` / `r` | Record recovery success without ending the trial. Sets `recovery_success` to true and saves the latest recovery timestamp in `recovery_success_time`. |
| `T` / `t` | Increment `wrong_target_count` by one without ending the trial. |
| `O` / `o` | Increment `overshoot_count` by one without ending the trial. |
| `Y` / `y` | End the trial as `success`, record `trial_end_time`, then prompt for an optional note. |
| `N` / `n` | End the trial as `participant_failure`, record `trial_end_time`, then prompt for an optional note. |
| `F` / `f` | End the trial as `technical_failure`, record `trial_end_time`, then prompt for an optional note. It advances to the next planned trial. |
| `notes` | Enter an optional note for a trial ended automatically by spoken grasp confirmation. |
| `resetparticipant` | Confirm the current participant ID to restart only that participant's experiment progress. |
| `C` / `c` | Save and close the app without recording `trial_end_time`. If used during an active trial, that trial remains active with a blank outcome and end time; the condition remains locked until the trial is ended with `Y`, `N`, or `F`. |
| `log` | Print the current Experiment participant's trial CSV and conversation CSV, clearly labeled. |
| `exportlog` | Copy both participant CSV files to the current laptop folder and print each destination path. |
| `clearlog` | Ask you to type `DELETE`, then delete both participant CSV files from the phone. |

`R`, `T`, and `O` are ignored unless a trial is active. A trial can be ended only once; another end command with no active trial is rejected. Starting while a trial is active or awaiting its note is also ignored. Y/N/F wait for Android confirmation before PowerShell prompts; Enter saves an empty note. For spoken automatic Y, run `notes` in the same loaded PowerShell terminal; it reports clearly if no note is pending. Android binds each note to a one-time token for the just-completed trial, rejects stale or duplicate submissions, and prints the NEXT TRIAL summary only after saving.

The helper automatically reads the current Experiment participant ID from the connected app. After loading it, run `log` to view both CSVs, `exportlog` to save existing files into the PowerShell terminal's current directory, or `clearlog` to confirm deletion from the phone. These commands use the same ADB discovery and package settings as the trial controls, and report an error if no Experiment participant is available. If either CSV does not exist yet, the helper reports that file and continues with the other.

The main CSV columns are `participant_id,condition,condition_trial_number,target_position,similar_object,guidance_side,accepted_target_object,invalid_target_request_count,trial_start_time,recovery_success,recovery_success_time,wrong_target_count,overshoot_count,outcome,trial_end_time,notes`. The planned trial is identified by participant, condition, and condition-trial number. Notes are CSV-quoted, including commas and quotes. The CSV is written to the app's private `files/experiment_logs/` directory as `participant_<ID>.csv` (for example, `participant_1.csv`). Trials from Conditions 0, 1, and 2 for that participant share this file. To access it, use Android Studio's Device Explorer or `adb shell run-as <applicationId> cat files/experiment_logs/<filename>`. Each event is saved immediately; private `SharedPreferences` is the authoritative recoverable trial state, including the active-trial pointer. Logger instances refresh against the participant's state revision before handling commands, and an active trial and its banana target are restored after activity recreation. Target loss, target clearing, O/T counters, and app lifecycle events do not end a trial; only Y, N, F, or `resetparticipant` clears the active-trial pointer. Expected condition is derived from completed outcomes even when a completed trial is still waiting for its optional note.

Conversation turns are written separately to `files/experiment_logs/participant_<ID>_conversation.csv` with columns `timestamp,participant_id,trial_number,condition,speaker,text`. The conversation CSV contains recognized text and spoken system text, not raw audio.

The Condition selector is in the existing **Settings** screen, visible only in Experiment mode. A condition change applies to recovery behavior immediately and is recorded for each trial when that trial starts. The selector is locked from `S` until `Y`, `N`, or `F`; closing the app with `C` leaves an open trial active and locked until it is completed. For example, trials 1–10 can use Condition 0, 11–20 Condition 1, and 21–30 Condition 2 in the same file.

| Column | Stored value |
|---|---|
| `participant_id` | Participant ID entered during experiment setup. |
| `condition` | Condition number (0, 1, or 2) active when that individual trial started. |
| `trial_number` | Automatically incremented participant-wide number; it does not reset when conditions change. |
| `target_object` | Current tracked target when the trial starts; `NA` if no target is active. |
| `trial_start_time` | Trial start timestamp in UTC ISO 8601 format. |
| `recovery_success` | `true` if `R`/`r` was pressed during the trial; otherwise `false`. |
| `recovery_success_time` | UTC ISO 8601 time of the latest `R`/`r` press; blank if none. |
| `wrong_target_count` | Number of `T`/`t` presses in the trial. |
| `overshoot_count` | Number of `O`/`o` presses in the trial. |
| `outcome` | `success`, `participant_failure`, or `system_failure`; blank if not ended with `Y`, `N`, or `F`. |
| `trial_end_time` | UTC ISO 8601 timestamp when ended with `Y`, `N`, or `F`; blank if not ended. |

The helper temporarily replaces PowerShell's built-in `r` (`Invoke-History`) alias; run `Remove-HansExperimentControls` to remove the shortcuts and restore the alias. Usage mode bypasses experiment setup and does not create experiment trial logs.
