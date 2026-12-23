"""A phone with one app, that keeps the platform's promises about access, saving and undoing."""

import json
from datetime import date
from typing import Any

from voice_agent.phone import App

FIND = {
    "name": "find-entry",
    "title": "Find Entry",
    "description": "Basic tool from the platform. Finds saved Entry items.",
    "inputSchema": {
        "type": "object",
        "properties": {
            "note": {"type": "string", "title": "Note"},
            "note-contains": {"type": "string", "title": "Note contains"},
            "value": {"type": "number", "title": "Number"},
        },
        "additionalProperties": False,
    },
    "annotations": {"readOnlyHint": True},
}
CHANGE = {
    "name": "change-entry",
    "title": "Change Entry",
    "description": "Basic tool from the platform. Changes one saved Entry.",
    "inputSchema": {
        "type": "object",
        "properties": {
            "_id": {"type": "string"},
            "_version": {"type": "integer"},
            "note": {"type": "string"},
            "value": {"type": "number"},
        },
        "required": ["_id", "_version"],
    },
    "annotations": {"readOnlyHint": False, "destructiveHint": True},
}
ADD = {
    "name": "add_entry",
    "title": "Add entry",
    "description": "The mini-app's own tool. Adds a new entry with a short note and a number.",
    "inputSchema": {
        "type": "object",
        "properties": {"note": {"type": "string"}, "value": {"type": "number"}},
        "required": ["note", "value"],
    },
    "annotations": {"readOnlyHint": False, "destructiveHint": False},
}

# As in a mini-app that Claude made.
FIND_DAY = {
    "name": "find-day",
    "description": "Basic tool from the platform. Finds saved Day items.",
    "inputSchema": {
        "type": "object",
        "properties": {
            "day": {"type": "string", "format": "date"},
            "note-contains": {"type": "string"},
        },
    },
    "annotations": {"readOnlyHint": True},
}
DELETE_DAY = {
    "name": "delete-day",
    "description": "Basic tool from the platform. Deletes one saved Day.",
    "inputSchema": {
        "type": "object",
        "properties": {"_id": {"type": "string"}, "_version": {"type": "integer"}},
        "required": ["_id", "_version"],
    },
    "annotations": {"readOnlyHint": False, "destructiveHint": True},
}
COUNT = {
    "name": "count_moods",
    "description": "Counts how many days the person felt each mood.",
    "inputSchema": {
        "type": "object",
        "properties": {"year": {"type": "integer"}, "month": {"type": "integer"}},
    },
    "annotations": {"readOnlyHint": True},
}
SET = {
    "name": "set_day",
    "description": "Sets the mood, the short note, or both for one day.",
    "inputSchema": {
        "type": "object",
        "properties": {
            "day": {"type": "string", "format": "date"},
            "mood": {"type": "string", "enum": ["Great", "Good", "Okay", "Low", "Rough"]},
            "note": {"type": "string"},
        },
        "required": ["day"],
    },
    "annotations": {"readOnlyHint": False},
}


class FakePhone:
    def __init__(self, name: str = "Quick Log"):
        self.app = App("a1", name)
        self.today: date | None = date(2026, 12, 22)
        self.offered = [FIND, CHANGE, ADD]
        self.records: list[dict[str, Any]] = [
            {"id": "r1", "version": 1, "data": {"note": "coffee", "value": 1}},
        ]
        self.calls: list[tuple[str, dict[str, Any]]] = []
        #: What each request changed.
        self.saved: dict[str, list[str]] = {}
        self.undone_in: list[str] = []
        #: How often the agent asked which apps there are.
        self.listed = 0
        self.answer: dict[str, Any] | None = None

        self.others: dict[App, list[dict[str, Any]]] = {}

    async def apps(self) -> list[App]:
        self.listed += 1
        return [*([self.app] if self.offered else []), *self.others]

    async def tools(self, app: App) -> list[dict[str, Any]]:
        return self.others.get(app, self.offered)

    async def call(self, request_id: str, app: App, tool: str, arguments: dict[str, Any]) -> dict[str, Any]:
        self.calls.append((tool, arguments))
        if self.answer is not None:
            return self.answer
        if tool.startswith("find-"):
            wanted = arguments.get("note-contains", arguments.get("day", ""))
            found = [r for r in self.records if wanted in json.dumps(r["data"])]
            result = {
                "content": [{"type": "text", "text": "Found."}],
                "structuredContent": {"records": found},
            }
            return {"status": "done", "result": result}
        if tool == "count_moods":
            return {"status": "done", "result": {"content": [{"type": "text", "text": "Good: 2 days."}]}}
        summary = f"{tool} in {app.name}"
        self.saved.setdefault(request_id, []).append(summary)
        return {"status": "done", "changed": [{"summary": summary, "items": []}]}

    async def undo_last(self, request_id: str) -> dict[str, Any]:
        self.undone_in.append(request_id)
        if self.answer is not None:
            return self.answer
        if not self.saved:
            return {"status": "refused", "message": "There is nothing to undo."}
        _, changes = self.saved.popitem()
        return {"status": "done", "changed": [{"takenBack": summary} for summary in changes]}
