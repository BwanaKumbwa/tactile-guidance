import re


EXPERIMENT_OBJECT_GROUPS = {
    "food": {"banana", "apple", "orange", "broccoli", "carrot", "sandwich", "hot dog", "pizza", "donut", "cake"},
    "furniture": {"chair", "couch", "bed", "dining table"},
    "decoration": {"potted plant", "book", "clock", "vase", "teddy bear"},
    "dishes": {"bottle", "wine glass", "cup", "fork", "knife", "spoon", "bowl"},
}
MULTIPLE_TARGETS_MESSAGE = "Experiment mode supports one target at a time. Please request one object."


def handleTargetNotVisible(condition: int, target: str, visible_objects: list) -> str:
    target_lower = target.lower()
    display_target = target[:1].upper() + target[1:]
    target_object = next(
        (obj for obj in visible_objects if not obj["is_hand"] and obj["label"].lower() == target_lower),
        None,
    )
    if target_object:
        detected = f"{display_target} detected."
        if not any(obj["is_hand"] for obj in visible_objects):
            return f"{detected} Please bring your hand into view to begin guidance."
        return detected

    if condition == 1:
        return (
            f"{display_target} is not currently in the field of view. Move the camera around to look for it. "
            f"I will notify you when it is detected."
        )
    if condition == 2:
        group = next(
            (objects for objects in EXPERIMENT_OBJECT_GROUPS.values() if target_lower in objects),
            None,
        )
        references = [
            obj for obj in visible_objects
            if not obj["is_hand"] and obj["label"].lower() in (group or set())
        ]
        if not references:
            return "Condition 2 not possible, no semantically similar object in view"
        reference = max(references, key=lambda obj: obj["confidence"])
        direction = "left" if reference["center_x"] < 1 / 3 else (
            "right" if reference["center_x"] > 2 / 3 else "center"
        )
        article = "an" if reference["label"][:1].lower() in "aeiou" else "a"
        return (
            f"{display_target} is not currently in the field of view. There is {article} {reference['label']} on the {direction}. "
            f"Move the camera towards it; the {target} may be nearby. "
            f"I will notify you when the {target} is detected."
        )
    return ""


def is_multiple_target_request(text: str, available_classes: list) -> bool:
    lowered = text.lower()
    if not re.search(
        r"\b(find|locate|guide|bring|grab|set target|add|look for|search for|where is|where are|i need|navigate|take me to|track)\b",
        lowered,
    ):
        return False
    mentioned = {
        class_name.lower()
        for class_name in available_classes
        if re.search(r"\b" + re.escape(class_name.lower()) + r"\b", lowered)
    }
    return len(mentioned) > 1 and bool(re.search(r"\b(and|or|then|both)\b|,", lowered))
