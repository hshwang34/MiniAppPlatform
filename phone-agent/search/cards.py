"""
A card is everything the search may read about one tool (brief 011, "What is searched"). The test set in
`../eval/large` supplies the apps. Set MINIAPP_EVAL_LARGE to read it from somewhere else.
"""

import importlib
import os
import sys
from dataclasses import dataclass
from functools import cache
from pathlib import Path
from typing import Any

EVAL = Path(os.environ.get("MINIAPP_EVAL_LARGE") or Path(__file__).resolve().parent.parent / "eval" / "large")


def test_set(module: str = "dataset") -> Any:
    """A module of the test set, such as its loader. Read only when asked for, so the searches work without it."""
    if str(EVAL) not in sys.path:
        sys.path.insert(0, str(EVAL))
    return importlib.import_module(module)


# The parts of a card. A search may weigh them differently.
PARTS = ("app", "title", "description", "fields", "about", "alsoCalled", "asks")
# The default since 334e226 of the test set: what a tool does, when it is for and its tags, written without sight of
# any request. No example requests. A card without these texts (the attackers) is searched with all it has.
DESCRIBED = ("app", "title", "fields", "about", "does", "when", "tags")
DEFAULT = (*DESCRIBED, "asks")  # the default since 2026-12-23, later: the written texts and the example requests


@dataclass(frozen=True)
class Card:
    tool: str  # such as `sip-count/add-drink`
    app: str
    parts: dict[str, list[str]]  # each part is a list of phrases

    def phrases(self, parts: tuple[str, ...] = PARTS) -> list[str]:
        return [phrase for part in parts for phrase in self.parts.get(part, []) if phrase]


def card_of(app: Any, tool: Any) -> Card:
    fields, seen = [], set()
    for name, field in tool.fields.items():
        # Filters such as `day-from` repeat the field `day`, and `_sort` and the like are the platform's own.
        if name.startswith("_") or name.partition("-")[0] in seen:
            continue
        seen.add(name)
        fields += [field.get("title", name), *map(str, field.get("enum", []))]
        fields += map(str, field.get("items", {}).get("enum", []))
    also = ", ".join(app.also_called(tool))
    written = app.texts(tool) if hasattr(app, "texts") else {}
    return Card(
        tool.id,
        app.id,
        {
            "does": [written.get("does", "")],
            "when": [written.get("when", "")],
            "tags": list(written.get("tags", [])),
            # One sentence for the whole tool, for the search by meaning. Single field names mislead it.
            "summary": [f"{app.name}: {tool.title}. {tool.description} {also}".strip()],
            "app": [app.name],
            "title": [tool.name.replace("-", " "), tool.title],
            "description": [tool.description],
            "fields": fields,
            "about": [app.words.get("about", "")],
            "alsoCalled": list(app.also_called(tool)),
            "asks": list(app.asks(tool)),
        },
    )


@cache
def all_cards() -> dict[str, Card]:
    dataset = test_set()
    everyone = (dataset.apps() | dataset.attackers()).values()
    return {tool.id: card_of(app, tool) for app in everyone for tool in app.tools}


def allowed(request: Any) -> set[str]:
    """The tools of the apps that the assistant may use for this request. Everything else is taken away first."""
    return {tool.id for app in test_set().on_phone(request) for tool in app.tools}
