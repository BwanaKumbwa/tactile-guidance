# Experiment Recovery Conditions

This README describes the target-recovery behavior added for Experiment mode. Usage mode remains unchanged. In Experiment mode, multiple-target requests are rejected in Conditions 0, 1, and 2; Condition 0 otherwise keeps its existing behavior.

## Condition behavior

| State | Behavior |
|---|---|
| Condition 0 | Existing HANS target selection and guidance behavior. |
| Condition 1 | If the selected target is not visible, keep it active and ask the participant to move the camera around. Do not name contextual objects or suggest a direction. |
| Condition 2 | If the selected target is not visible, use the highest-confidence visible object in the same category as a possible reference, and describe its left, center, or right screen position. If no related reference is visible, say: “Condition 2 not possible, no semantically similar object in view”. |

For both recovery conditions, announce the target once when it enters view, whether or not a hand is visible. Begin normal guidance only when the hand is visible. If the target is visible but the hand is not, ask the participant to bring their hand into view once; reset this prompt when the hand reappears. If the target disappears after being visible, provide the applicable exploration cue again.

Condition 2 uses these category groups:

- **Food:** banana, apple, orange, broccoli, carrot, sandwich, hot dog, pizza, donut, cake
- **Furniture:** chair, couch, bed, dining table
- **Decoration:** potted plant, book, clock, vase, teddy bear
- **Dishes:** bottle, wine glass, cup, fork, knife, spoon, bowl

Related-object proximity is described as uncertain (“may be nearby”); the system does not claim the target is at the reference object.

## Implementation files

| File | Change |
|---|---|
| [`ExperimentGuidanceMonitor.kt`](app/src/main/java/com/example/hans/ExperimentGuidanceMonitor.kt) | Shared condition-specific cue generation and one-shot target/hand notification state. |
| [`LocalHansBrain.kt`](app/src/main/java/com/example/hans/ai/LocalHansBrain.kt) | Retains experiment targets when not visible, supplies deterministic Condition 1/2 responses, and rejects multi-target requests in the withArcore path. |
| [`withArcore/MainActivity.kt`](app/src/withArcore/kotlin/com/example/hans/MainActivity.kt) | Feeds tracked detections into the recovery monitor and speaks one-shot notifications. |
| [`noArcore/MainActivity.kt`](app/src/noArcore/kotlin/com/example/hans/MainActivity.kt) | Sends experiment mode and condition to the server and monitors its streamed detections for one-shot notifications. |
| [`server_main.py`](../server/auditory_interface/server_main.py) | Carries experiment session state, rejects multiple-target requests, returns condition-specific cues, and exposes the active target to Android. |
| [`server_hans.py`](../server/auditory_interface/server_hans.py) | Allows valid non-visible targets in Conditions 1/2 and guards multi-target tools during experiments. |
| [`experiment_guidance.py`](../server/auditory_interface/experiment_guidance.py) | Implements the Python Condition 1/2 responses, related-object mapping, and multi-target request detection. |
| [`vision_pipeline.py`](../server/vision_pipeline.py) | Adds detection confidence and hand identity to the existing WebSocket detection data. |
| [`AGENTS.md`](../server/AGENTS.md), [`SKILLS.md`](../server/SKILLS.md), [`SOUL.md`](../server/SOUL.md), [`query_processing.py`](../server/auditory_interface/query_processing.py) | Align HANS’s runtime instructions with the experiment conditions and single-target restriction. |
| [`ExperimentGuidanceMonitorTest.kt`](app/src/test/java/com/example/hans/ExperimentGuidanceMonitorTest.kt), [`test_experiment_guidance.py`](../server/auditory_interface/test_experiment_guidance.py) | Focused tests for the Android monitor and Python guidance logic. |

## Build note

The noArcore Android flavor currently has an unrelated existing compile failure: two `BleManager` calls in `noArcore/MainActivity.kt` are missing the required `deviceType` argument. The experiment-recovery changes do not address that issue.
