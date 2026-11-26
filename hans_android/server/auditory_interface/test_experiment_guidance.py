import unittest

from experiment_guidance import (
    MULTIPLE_TARGETS_MESSAGE,
    handleTargetNotVisible,
    is_multiple_target_request,
)


class ExperimentGuidanceTest(unittest.TestCase):
    def test_condition_one_uses_generic_camera_exploration(self):
        self.assertEqual(
            handleTargetNotVisible(1, "cup", []),
            "Cup is not currently in the field of view. Move the camera around to look for it. "
            "I will notify you when it is detected.",
        )

    def test_condition_two_uses_highest_confidence_related_reference(self):
        visible = [
            {"label": "apple", "confidence": 0.99, "center_x": 0.2, "is_hand": False},
            {"label": "bottle", "confidence": 0.85, "center_x": 0.8, "is_hand": False},
        ]
        self.assertEqual(
            handleTargetNotVisible(2, "cup", visible),
            "Cup is not currently in the field of view. There is a bottle on the right. "
            "Move the camera towards it; the cup may be nearby. I will notify you when the cup is detected.",
        )

    def test_condition_two_without_reference_says_no_related_object(self):
        self.assertEqual(
            handleTargetNotVisible(
                2,
                "cup",
                [{"label": "chair", "confidence": 0.9, "center_x": 0.5, "is_hand": False}],
            ),
            "Condition 2 not possible, no semantically similar object in view",
        )

    def test_condition_two_assigns_midpoint_reference_to_right(self):
        visible = [{"label": "bottle", "confidence": 0.9, "center_x": 0.5, "is_hand": False}]
        response = handleTargetNotVisible(2, "cup", visible)
        self.assertIn("bottle on the right", response)

    def test_target_detection_does_not_depend_on_hand_visibility(self):
        self.assertEqual(
            handleTargetNotVisible(
                1,
                "cup",
                [{"label": "cup", "confidence": 0.9, "center_x": 0.5, "is_hand": False}],
            ),
            "Cup detected. Please bring your hand into view to begin guidance.",
        )

    def test_only_experiment_target_requests_with_multiple_objects_are_blocked(self):
        classes = ["cup", "bottle", "chair"]
        self.assertTrue(is_multiple_target_request("find the cup and bottle", classes))
        self.assertTrue(is_multiple_target_request("where is the cup and bottle", classes))
        self.assertFalse(is_multiple_target_request("find the cup beside the bottle", classes))
        self.assertFalse(is_multiple_target_request("find the cup and bottle", []))
        self.assertEqual(
            MULTIPLE_TARGETS_MESSAGE,
            "Experiment mode supports one target at a time. Please request one object.",
        )


if __name__ == "__main__":
    unittest.main()
