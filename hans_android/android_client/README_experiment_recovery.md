# Experiment Recovery Conditions

This README describes the target-recovery behavior added for Experiment mode. Usage mode remains unchanged, including its existing support for adding non-visible targets through the multi-target list tool. In the noArcore server path, the single-target fuzzy matcher still selects from visible detections; the multi-target list can contain visible and non-visible targets. The withArcore local brain can already set a valid COCO target even when it is not currently visible. Condition 0 preserves each app flavor’s existing target behavior, except that Experiment mode now rejects requests for more than one target in every condition.

## Condition behavior

| State | Behavior |
|---|---|
| Condition 0 | Existing HANS target selection and guidance behavior. If the selected target is visible but the hand is not, ask the participant to bring their hand into view once; reset the prompt when the hand reappears. |
| Condition 1 | If the selected target is not visible, keep it active and ask the participant to move the camera around. Do not name contextual objects or suggest a direction. |
| Condition 2 | If the selected target is not visible, use the highest-confidence currently visible object in the same category as a possible reference. Derive LEFT/RIGHT from its live bounding-box center: positions below 0.5 are left; the exact midpoint and positions above it are right. If no related object is currently visible, say: “Condition 2 not possible, no similar object detected. Move the camera.” When a suitable object appears later, issue the live visual cue then. The JSON `guidance_side` remains planned-layout metadata and is not evidence for the spoken hint. |

In every Experiment condition, if the selected target is visible but the hand is not, ask the participant to bring their hand into view once; reset this prompt when the hand reappears. Begin normal guidance only when the hand is visible. For Conditions 1 and 2, also announce the target once when it enters view, whether or not a hand is visible. If the target disappears after being visible, provide the applicable exploration cue again.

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
| [`ExperimentGuidanceMonitor.kt`](app/src/main/java/com/example/hans/ExperimentGuidanceMonitor.kt) | Shared state machine used by both Android app flavors. It matches current visible labels to the active target, chooses the highest-confidence live related object for Condition 2, and derives LEFT/RIGHT from that detection's current image position, assigning the exact midpoint to RIGHT. It prompts for the hand once whenever the target is visible without a hand in any Experiment condition, and announces target detection on visibility transitions in Conditions 1/2. It tracks the last live reference cue to avoid repeating speech every frame while allowing a new cue when the live reference or side changes. |
| [`LocalHansBrain.kt`](app/src/main/java/com/example/hans/ai/LocalHansBrain.kt) | Implements the withArcore target-request path. In Experiment mode it rejects requests naming multiple supported objects and refuses multiple `set_target` tool calls. For Conditions 1/2 it keeps a selected target active when absent and returns the condition-specific recovery response from the current detections; it also reports target and hand state for supported open-vocabulary selections. Usage and Condition 0 retain their existing response path. |
| [`withArcore/MainActivity.kt`](app/src/withArcore/kotlin/com/example/hans/MainActivity.kt) | Connects `LocalHansBrain` to the shared monitor. It initializes monitor state when a target is selected, supplies tracked camera detections and hand detections on each frame, and speaks only messages returned for a state transition. The existing haptic-navigation call and its detection inputs remain unchanged. |
| [`noArcore/MainActivity.kt`](app/src/noArcore/kotlin/com/example/hans/MainActivity.kt) | Adds the saved Experiment mode and condition to each `/api/command` request. It reads the backend’s active target and streamed detection boxes, including confidence and hand identity, then feeds those updates into the same monitor so target and hand notifications follow the same one-shot rules as the withArcore flavor. |
| [`ExperimentGuidanceMonitorTest.kt`](app/src/test/java/com/example/hans/ExperimentGuidanceMonitorTest.kt) | JVM unit tests for generic Condition 1 wording, Condition 2 confidence-based reference selection and direction, delayed reference-object cues, one-shot target/hand prompts, re-announcement after a target leaves and re-enters view, and the Condition 0 hand prompt without recovery announcements. |

### Python server

| File | Description |
|---|---|
| [`server_main.py`](../server/auditory_interface/server_main.py) | Stores the selected mode and condition with each phone command so MCP tools can access the current experiment session. When a target list is sent, the accepted target is updated immediately in `SharedState` before being passed to the vision pipeline, so Android receives the correct active target without delay. In Experiment mode, multi-target requests are rejected, and recovery responses use fixed wording based on the currently visible objects instead of free-form model replies. |
| [`server_hans.py`](../server/auditory_interface/server_hans.py) | Reads experiment mode, condition, and available COCO classes from the internal state endpoint. In Conditions 1/2, its single-target fuzzy matcher can select a valid class even when absent from the current detections. In Usage and Condition 0, the existing server fuzzy matcher still relies on visible objects; Usage’s multi-target list tool continues to allow non-visible targets. In Experiment mode, list tools reject more than one target. For list-setting calls, the tools check both HTTP failures and the server’s JSON error status and return the error message rather than claiming the update succeeded. |
| [`experiment_guidance.py`](../server/auditory_interface/experiment_guidance.py) | Contains server-side response helpers that do not depend on FastAPI or Android. Condition 1 returns only the generic camera-exploration cue. Condition 2 groups the specified COCO labels, selects the related visible object with the highest confidence, and reports left or right based on which half of the image contains it (the midpoint maps right). It also handles a visible target with no visible hand and recognizes multi-target request phrasing for rejection. |
| [`vision_pipeline.py`](../server/vision_pipeline.py) | Extends each existing WebSocket detection record with the detector confidence and a Boolean hand marker derived from the hand-model class range. Android uses these fields for reference ranking and hand-visibility state; no detector thresholds or target detection behavior are changed here. |
| [`test_experiment_guidance.py`](../server/auditory_interface/test_experiment_guidance.py) | Python unit tests for Condition 1’s generic wording; Condition 2’s highest-confidence related reference and left/right direction, including midpoint handling; no-reference response; target detection with no visible hand; and multi-target request detection. The reference-selection and direction tests apply to Condition 2, not Condition 1. |

### HANS runtime instructions

| File | Description |
|---|---|
| [`AGENTS.md`](../server/AGENTS.md) | This is HANS’s runtime decision guide. “Multi-target handling is limited to Usage mode” means the existing multi-target list tool remains available during Usage, but any request for more than one target is refused during Experiment Conditions 0, 1, and 2. It also tells HANS to retain a valid non-visible target in Conditions 1/2 and apply the condition-specific exploration cue. |
| [`SKILLS.md`](../server/SKILLS.md) | Describes when HANS should use single-target versus multi-target tools and specifies the recovery response, related-object categories, one-time target detection announcement, and one-time hand prompt. |
| [`SOUL.md`](../server/SOUL.md) | Adds the experiment-specific behavioral principles: participant agency, honest uncertainty, target retention, no premature guidance promises, and the same single-target restriction across experiment conditions. |
| [`query_processing.py`](../server/auditory_interface/query_processing.py) | Updates the server’s core LLM prompt to explain the tool-specific rules: Usage and Condition 0 keep their existing single-target fuzzy-matching behavior; Usage’s multi-target list may include objects that are not visible; and Conditions 1/2 accept one valid target even if it is not visible. It also directs the model to reject multiple targets in every Experiment condition. |

## Build note

The noArcore Android flavor currently has an unrelated existing compile failure: two `BleManager` calls in `noArcore/MainActivity.kt` are missing the required `deviceType` argument. The experiment-recovery changes do not address that issue.
