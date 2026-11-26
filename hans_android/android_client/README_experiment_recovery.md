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

### Android application

| File | Detailed description |
|---|---|
| [`ExperimentGuidanceMonitor.kt`](app/src/main/java/com/example/hans/ExperimentGuidanceMonitor.kt) | Shared state machine used by both Android app flavors. It matches visible labels to the active target, chooses the highest-confidence related object for Condition 2, and derives left/center/right from its horizontal image position. It remembers whether the target was visible, whether a hand prompt has already been spoken, and which reference object was last cued, preventing repeated speech on every frame while allowing a new announcement after a visibility transition. |
| [`LocalHansBrain.kt`](app/src/main/java/com/example/hans/ai/LocalHansBrain.kt) | Implements the withArcore target-request path. In Experiment mode it rejects requests naming multiple supported objects and refuses multiple `set_target` tool calls. For Conditions 1/2 it keeps a selected target active when absent and returns the condition-specific recovery response from the current detections; it also reports target and hand state for supported open-vocabulary selections. Usage and Condition 0 retain their existing response path. |
| [`withArcore/MainActivity.kt`](app/src/withArcore/kotlin/com/example/hans/MainActivity.kt) | Connects `LocalHansBrain` to the shared monitor. It initializes monitor state when a target is selected, supplies tracked camera detections and hand detections on each frame, and speaks only messages returned for a state transition. The existing haptic-navigation call and its detection inputs remain unchanged. |
| [`noArcore/MainActivity.kt`](app/src/noArcore/kotlin/com/example/hans/MainActivity.kt) | Adds the saved Experiment mode and condition to each `/api/command` request. It reads the backend’s active target and streamed detection boxes, including confidence and hand identity, then feeds those updates into the same monitor so target and hand notifications follow the same one-shot rules as the withArcore flavor. |
| [`ExperimentGuidanceMonitorTest.kt`](app/src/test/java/com/example/hans/ExperimentGuidanceMonitorTest.kt) | JVM unit tests for generic Condition 1 wording, Condition 2 confidence-based reference selection and direction, delayed reference-object cues, one-shot target/hand prompts, re-announcement after a target leaves and re-enters view, and the absence of recovery prompts in Condition 0. |

### Python server

| File | Detailed description |
|---|---|
| [`server_main.py`](../server/auditory_interface/server_main.py) | Stores the current phone-supplied mode and condition so MCP tools can read the experiment context. It rejects multi-target requests and target lists in Experiment mode, synchronizes target selection into shared state, and returns the active target to Android. When a recovery-condition target is selected, it generates a deterministic response from the visible-object snapshot instead of relying on free-form model wording. |
| [`server_hans.py`](../server/auditory_interface/server_hans.py) | Reads experiment mode, condition, and available object classes from the internal state endpoint. In Conditions 1/2, the single-target fuzzy matcher can select a valid COCO target even when it is not currently visible. The direct list-setting and add-to-list tools reject multiple targets during any Experiment condition and surface errors returned by the server. |
| [`experiment_guidance.py`](../server/auditory_interface/experiment_guidance.py) | Contains the server-side, dependency-light recovery response logic and category map. It formats Condition 1 exploration text, selects the highest-confidence Condition 2 reference and its direction, handles target-visible/hand-missing wording, and detects multi-object target requests. |
| [`vision_pipeline.py`](../server/vision_pipeline.py) | Extends each existing WebSocket detection record with the detector confidence and a Boolean hand marker derived from the hand-model class range. Android uses these fields for reference ranking and hand-visibility state; no detector thresholds or target detection behavior are changed here. |
| [`test_experiment_guidance.py`](../server/auditory_interface/test_experiment_guidance.py) | Python unit tests for Condition 1 wording, selecting the strongest related reference and its direction, the exact no-reference response, target detection with no visible hand, and identifying multi-target requests. |

### HANS runtime instructions

| File | Detailed description |
|---|---|
| [`AGENTS.md`](../server/AGENTS.md) | Updates the runtime decision flow so multi-target handling is limited to Usage mode, while Experiment mode permits only one target in every condition. It documents non-visible target retention and the different exploration behavior for Conditions 1 and 2. |
| [`SKILLS.md`](../server/SKILLS.md) | Describes when HANS should use single-target versus multi-target tools and specifies the recovery response, related-object categories, one-time target detection announcement, and one-time hand prompt. |
| [`SOUL.md`](../server/SOUL.md) | Adds the experiment-specific behavioral principles: participant agency, honest uncertainty, target retention, no premature guidance promises, and the same single-target restriction across experiment conditions. |
| [`query_processing.py`](../server/auditory_interface/query_processing.py) | Updates the server’s core LLM prompt so its tool-selection instructions distinguish Usage/Condition 0 visibility behavior from non-visible target acceptance in Conditions 1/2, and limit multiple targets to Usage mode. |

## Build note

The noArcore Android flavor currently has an unrelated existing compile failure: two `BleManager` calls in `noArcore/MainActivity.kt` are missing the required `deviceType` argument. The experiment-recovery changes do not address that issue.
