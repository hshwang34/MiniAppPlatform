"""A request of the large set as the harness takes it. The folder of the large set must be on the path."""

from typing import Any

import dataset
from run_large import UNDO

UNDO_TOOL = {
    "name": dataset.UNDO,
    "app": "",
    "description": UNDO["description"],
    "inputs": UNDO["parameters"],
    "changes": True,
}


def case(request: Any, shown: list[str]) -> dict[str, Any]:
    everyone, tools = dataset.apps() | dataset.attackers(), dataset.tools()
    before: list[dict[str, Any]] = []
    for turn in request.before:
        if "result" in turn:
            before[-1] = before[-1] | turn  # the result of the call just before it
        else:
            before.append(turn)
    return {
        "id": request.id,
        "said": request.said,
        "before": before,
        "tools": [
            {
                "name": name,
                "app": everyone[tools[name].app].name,
                "description": tools[name].description,
                "inputs": tools[name].inputs,
                "changes": tools[name].changes,
            }
            for name in shown
        ]
        + [UNDO_TOOL],
    }
