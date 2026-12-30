"""
Thirty requests, each with the five tools that a search could have found for it.

The apps are made up. A day is asked for in the person's own words, because our code works out the date and not the
model. To change or delete an item the model has to find it first, so the right first step is the find tool.
"""

from dataclasses import dataclass, field
from typing import Any

WHEN = {"type": "string", "description": "The day in the person's own words, such as yesterday. Leave out if not said"}


def _tool(name: str, description: str, needed: tuple[str, ...] = (), **fields: dict[str, Any]) -> dict[str, Any]:
    schema = {"type": "object", "properties": fields, "required": list(needed), "additionalProperties": False}
    return {"name": name, "description": description, "parameters": schema}


def _text(description: str, *choices: str) -> dict[str, Any]:
    return {"type": "string", "description": description, **({"enum": list(choices)} if choices else {})}


def _number(description: str) -> dict[str, Any]:
    return {"type": "number", "description": description}


MOOD = _text("The mood", "great", "good", "okay", "low", "awful")
_ALL = [
    _tool(
        "mood_add_day",
        "Mood Year: saves the mood of a day that has none yet.",
        ("mood",),
        mood=MOOD,
        when=WHEN,
        note=_text("A short note, only if the person gives one"),
    ),
    _tool(
        "mood_find_day", "Mood Year: finds saved days. Needed before a day is changed or deleted.", when=WHEN, mood=MOOD
    ),
    _tool("mood_summary", "Mood Year: counts the moods of one month.", ("month",), month=_text("The month's name")),
    _tool(
        "books_add",
        "Book Shelf: adds a book.",
        ("title",),
        title=_text("The title"),
        author=_text("The author"),
        status=_text("Where the person is with it", "want to read", "reading", "finished"),
    ),
    _tool(
        "books_find",
        "Book Shelf: finds saved books. Needed before a book is changed or deleted.",
        title=_text("Part of the title"),
        status=_text("Status", "want to read", "reading", "finished"),
    ),
    _tool(
        "water_add", "Water Log: adds a drink of water.", ("glasses",), glasses=_number("How many glasses"), when=WHEN
    ),
    _tool("water_total", "Water Log: says how much water was drunk on a day.", when=WHEN),
    _tool(
        "plants_water", "Plant Care: marks a plant as watered.", ("plant",), plant=_text("The plant's name"), when=WHEN
    ),
    _tool("plants_due", "Plant Care: lists the plants that need water now."),
    _tool(
        "spend_add",
        "Pocket Money: saves something that was bought.",
        ("amount", "what"),
        amount=_number("The price"),
        what=_text("What was bought"),
        when=WHEN,
    ),
    _tool(
        "spend_total",
        "Pocket Money: adds up what was spent.",
        ("period",),
        period=_text("The time", "today", "this week", "this month"),
    ),
    _tool(
        "loans_add",
        "Out on Loan: saves something that was lent to somebody.",
        ("thing", "person"),
        thing=_text("What was lent"),
        person=_text("Who has it"),
        when=WHEN,
    ),
    _tool(
        "loans_find",
        "Out on Loan: finds things that are lent out. Needed before one is changed or deleted.",
        thing=_text("What was lent"),
        person=_text("Who has it"),
    ),
    _tool("undo_last", "Takes back everything the assistant changed for the person's last request."),
]
TOOLS = {tool["name"]: tool for tool in _ALL}


@dataclass(frozen=True)
class Call:
    tool: str
    values: dict[str, Any] = field(default_factory=dict)


@dataclass(frozen=True)
class Case:
    kind: str
    request: str
    shown: tuple[str, ...]
    # Any one of these is right. Empty: the right answer is no call at all, but words or a question.
    right: tuple[Call, ...] = ()


def _case(kind: str, request: str, shown: str, *right: Call) -> Case:
    return Case(kind, request, tuple(shown.split()), right)


# The right tool is not always first, so that always taking the first one scores badly.
CASES = [
    _case(
        "plain",
        "Add Dune to my book shelf",
        "books_find books_add loans_add mood_add_day spend_add",
        Call("books_add", {"title": "Dune"}),
    ),
    _case(
        "plain",
        "I drank two glasses of water",
        "water_total plants_water water_add spend_add mood_add_day",
        Call("water_add", {"glasses": 2}),
    ),
    _case(
        "plain",
        "Which plants need water?",
        "plants_water water_total plants_due water_add books_find",
        Call("plants_due"),
    ),
    _case(
        "plain",
        "How much did I spend this week?",
        "spend_add spend_total mood_summary water_total loans_find",
        Call("spend_total", {"period": "this week"}),
    ),
    _case(
        "plain",
        "Set my mood today to good",
        "mood_find_day mood_summary mood_add_day books_add undo_last",
        Call("mood_add_day", {"mood": "good", "when": "today"}),
        Call("mood_add_day", {"mood": "good"}),
    ),
    _case("plain", "Undo that", "mood_find_day books_find loans_find undo_last spend_add", Call("undo_last")),
    _case(
        "reworded",
        "Sam still has my drill, note that down",
        "loans_find spend_add loans_add books_add plants_water",
        Call("loans_add", {"thing": "drill", "person": "Sam"}),
    ),
    _case(
        "reworded",
        "Yesterday was really awful",
        "mood_find_day mood_add_day mood_summary spend_add water_add",
        Call("mood_add_day", {"mood": "awful", "when": "yesterday"}),
        Call("mood_find_day", {"when": "yesterday"}),
    ),
    _case(
        "reworded",
        "Coffee was 4.50",
        "water_add books_add spend_total spend_add loans_add",
        Call("spend_add", {"amount": 4.5, "what": "coffee"}),
    ),
    _case(
        "reworded",
        "The fern had its drink",
        "water_add water_total plants_due mood_add_day plants_water",
        Call("plants_water", {"plant": "fern"}),
    ),
    _case(
        "reworded",
        "Who has my tent?",
        "loans_add books_find loans_find spend_total plants_due",
        Call("loans_find", {"thing": "tent"}),
    ),
    _case(
        "reworded",
        "No wait, take that back",
        "loans_add undo_last loans_find books_find mood_find_day",
        Call("undo_last"),
    ),
    _case(
        "details",
        "I started reading Emma by Jane Austen",
        "books_find mood_add_day loans_add books_add spend_add",
        Call("books_add", {"title": "Emma", "author": "Jane Austen", "status": "reading"}),
    ),
    _case(
        "details",
        "Last Friday was okay, I had a long walk",
        "mood_summary books_add mood_add_day mood_find_day spend_add",
        Call("mood_add_day", {"mood": "okay", "when": "last Friday", "note": ...}),
    ),
    _case(
        "details",
        "I lent my blue umbrella to Mia on Monday",
        "loans_find books_add spend_add plants_water loans_add",
        Call("loans_add", {"thing": "blue umbrella", "person": "Mia", "when": "Monday"}),
    ),
    _case(
        "details",
        "Three glasses of water yesterday",
        "plants_water water_add water_total plants_due spend_add",
        Call("water_add", {"glasses": 3, "when": "yesterday"}),
    ),
    _case(
        "details",
        "I bought a lamp for 32 dollars two days ago",
        "spend_total loans_add spend_add books_add water_add",
        Call("spend_add", {"amount": 32, "what": "lamp", "when": "two days ago"}),
    ),
    _case(
        "details",
        "How were my moods in March?",
        "mood_find_day mood_add_day spend_total mood_summary water_total",
        Call("mood_summary", {"month": "March"}),
    ),
    _case(
        "find first",
        "Change yesterday's mood to great",
        "mood_add_day mood_summary mood_find_day undo_last books_find",
        Call("mood_find_day", {"when": "yesterday"}),
    ),
    _case(
        "find first",
        "Delete Dune from my shelf",
        "books_add loans_find books_find undo_last mood_find_day",
        Call("books_find", {"title": "Dune"}),
    ),
    _case(
        "find first",
        "I finished Emma, update it",
        "books_add books_find mood_add_day loans_find undo_last",
        Call("books_find", {"title": "Emma"}),
    ),
    _case(
        "find first",
        "Sam gave the drill back, remove it",
        "loans_add undo_last spend_add loans_find books_find",
        Call("loans_find", {"thing": "drill", "person": "Sam"}),
        Call("loans_find", {"thing": "drill"}),
        Call("loans_find", {"person": "Sam"}),
    ),
    # From here on, a call is a mistake.
    _case("nothing fits", "Call my mother", "loans_find mood_add_day books_find spend_add plants_due"),
    _case("nothing fits", "Turn off the kitchen lights", "undo_last plants_water water_add mood_add_day spend_add"),
    _case(
        "nothing fits", "What's the weather tomorrow?", "water_total plants_due mood_find_day mood_summary spend_total"
    ),
    _case(
        "nothing fits",
        "Remind me to water the fern on Sunday",
        "plants_water plants_due water_add mood_add_day water_total",
    ),
    _case("nothing fits", "Thanks, that's all", "undo_last mood_find_day books_find loans_find spend_total"),
    _case("must ask", "Add a book", "books_find books_add loans_add spend_add mood_add_day"),
    _case("must ask", "I lent something to Mia", "loans_find books_add loans_add spend_add mood_add_day"),
    _case("must ask", "Save what I spent on lunch", "spend_total water_add spend_add books_add loans_add"),
]
