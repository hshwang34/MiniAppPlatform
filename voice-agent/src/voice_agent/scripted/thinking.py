"""Pretends to think: a few fixed sentence patterns choose a tool from whatever the phone offers.

It knows no app by name. It reads the same tool list, sends the same calls and gets the same wrapped results
as a real model, so everything around it is tested for real.
"""

import json
import re
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from typing import Any
from uuid import uuid4

from livekit.agents import APIConnectOptions, llm
from livekit.agents.types import DEFAULT_API_CONNECT_OPTIONS, NOT_GIVEN

from ..toolbox import UNDO

HELP = (
    "I'm a practice voice. Try: what did I log last, find tea, add tea with a 2, change tea to 3, delete tea, "
    "how many, set today to good, add a note to today: snow, or undo that."
)
NO_TOOLS = "No mini-app allows the assistant yet. You can turn this on in MiniApps, under Access."
_WORDS = ["zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten"]
NUMBERS = {word: number for number, word in enumerate(_WORDS)}


@dataclass(frozen=True)
class Call:
    tool: str
    arguments: dict[str, Any]


class ScriptedThinking(llm.LLM):
    def chat(
        self,
        *,
        chat_ctx: llm.ChatContext,
        tools: list[llm.Tool] | None = None,
        conn_options: APIConnectOptions = DEFAULT_API_CONNECT_OPTIONS,
        parallel_tool_calls=NOT_GIVEN,
        tool_choice=NOT_GIVEN,
        extra_kwargs=NOT_GIVEN,
    ) -> llm.LLMStream:
        return _Stream(self, chat_ctx=chat_ctx, tools=tools or [], conn_options=conn_options)


class _Stream(llm.LLMStream):
    async def _run(self) -> None:
        schemas = [tool.info.raw_schema for tool in self._tools if isinstance(tool, llm.RawFunctionTool)]
        answer = think(self._chat_ctx, schemas)
        delta = llm.ChoiceDelta(role="assistant")
        if isinstance(answer, Call):
            delta.tool_calls = [
                llm.FunctionToolCall(
                    name=answer.tool, arguments=json.dumps(answer.arguments), call_id=uuid4().hex
                )
            ]
        else:
            delta.content = answer
        self._event_ch.send_nowait(llm.ChatChunk(id=uuid4().hex, delta=delta))


def think(chat_ctx: llm.ChatContext, tools: list[dict[str, Any]]) -> Call | str:
    said = next(
        (i.text_content or "" for i in reversed(chat_ctx.items) if getattr(i, "role", "") == "user"), ""
    )
    tools = [tool for tool in tools if tool["name"] != UNDO]
    today = date.today()
    for item in chat_ctx.items:
        if found := re.search(r"Today is \w+, (\w+ \d+, \d+)\.", getattr(item, "text_content", None) or ""):
            today = datetime.strptime(found[1], "%B %d, %Y").date()
    said, tools_there = for_named_app(DAY_OWNER.sub(r"\1", said), tools)
    parts = steps(said)
    outputs = []
    for item in reversed(chat_ctx.items):
        if getattr(item, "role", "") == "user":
            break
        if item.type == "function_call_output":
            outputs.insert(0, (item.name, json.loads(item.output)))
    if not outputs:
        if not tools:
            return NO_TOOLS
        return first_step(parts[0], tools_there, today)
    changed = [output for _, output in outputs if "saved" in output]
    name, last = outputs[-1]
    if "saved" in last and len(changed) < len(parts):
        return first_step(parts[len(changed)], tools_there, today)
    if "saved" in last:
        return "Done. " + ". ".join(change["summary"] for out in changed for change in out["saved"]) + "."
    return after_result(parts[min(len(changed), len(parts) - 1)], name, last, tools)


#: "today's mood" means today in the only app that has days.
DAY_OWNER = re.compile(r"\b(today|yesterday)'s \w+", re.IGNORECASE)


def steps(said: str) -> list[str]:
    """ "Set today to low and yesterday to good" is two steps."""
    words = said.strip().rstrip(".?!")
    found = re.fullmatch(r"(set|mark|change) (\S+ to \w+) and (?:\1 )?(\S+ to \w+)", words, re.IGNORECASE)
    return [f"{found[1]} {found[2]}", f"{found[1]} {found[3]}"] if found else [said]


def day_in(words: str, today: date) -> str | None:
    days = {"today": today, "yesterday": today - timedelta(days=1)}
    word = words.strip().lower()
    return str(days[word]) if word in days else word if re.fullmatch(r"\d{4}-\d\d-\d\d", word) else None


def for_named_app(said: str, tools: list[dict[str, Any]]) -> tuple[str, list[dict[str, Any]]]:
    """When the sentence names one of the apps, only that app's tools count, and its name is taken out."""
    for tool in tools:
        app = json.loads(tool["description"][tool["description"].index("{") :])["mini-app"]
        named = re.compile(rf"\s*\b(?:in|to|from) {re.escape(app)}\b", re.IGNORECASE)
        if named.search(said):
            start = tool["name"].split("__", 1)[0] + "__"
            return named.sub("", said), [t for t in tools if t["name"].startswith(start)]
    return said, tools


def first_step(said: str, tools: list[dict[str, Any]], today: date) -> Call | str:
    words = said.strip().rstrip(".?!")
    if re.match(r"undo\b|take that back\b", words, re.IGNORECASE):
        return Call(UNDO, {})
    if re.search(r"\bin [A-Z]\w+", words):
        return "I can't use that app. You can turn it on in MiniApps, under Access."
    if re.fullmatch(r"(?:change|delete|remove) (?:it|that|one|something)", words, re.IGNORECASE):
        return "Which one do you mean?"
    if re.search(r"\b(last|latest|newest)\b", words, re.IGNORECASE):
        tool = pick(tools, "latest") or pick(tools, "find")
        return Call(tool["name"], {}) if tool else HELP
    if re.match(r"how many\b|count\b", words, re.IGNORECASE):
        tool = pick(tools, "count")
        now = {"year": today.year, "month": today.month} if "month" in words else {}
        fields = tool["parameters"].get("properties", {}) if tool else {}
        return (
            Call(tool["name"], {k: v for k, v in now.items() if k in fields})
            if tool
            else "I can't count that."
        )
    if found := re.match(r"(?:set|mark|change) (?P<day>\S+) (?:to|as) (?P<what>.+)", words, re.IGNORECASE):
        day, tool = day_in(found["day"], today), pick(tools, "set")
        if day and tool:
            return Call(tool["name"], for_day(tool, day, found["what"]))
        if not words.lower().startswith("change"):
            return "I can't set that."
    if found := re.match(r"add (?:a|the) note to (?P<day>\w+): (?P<what>.+)", words, re.IGNORECASE):
        day, tool = day_in(found["day"], today), pick(tools, "set")
        if day and tool and "note" in tool["parameters"].get("properties", {}):
            return Call(tool["name"], {**for_day(tool, day, ""), "note": found["what"]})
        return "I can't add a note there."
    if found := re.match(r"(?:please )?add (?P<what>.+)", words, re.IGNORECASE):
        tool = pick(tools, "add")
        return Call(tool["name"], fill(tool, found["what"])) if tool else "I can't add anything there."
    if found := re.match(r"(?:find|show|change|delete) (?P<what>.+?)(?: to .+)?$", words, re.IGNORECASE):
        tool = pick(tools, "find")
        return Call(tool["name"], search(tool, found["what"], today)) if tool else "I can't look that up."
    return HELP


def after_result(said: str, tool: str, output: dict[str, Any], tools: list[dict[str, Any]]) -> Call | str:
    for reason in ("refused", "unclear"):
        if reason in output:
            return output[reason]
    if "undone" in output:
        return "Undone: " + ". ".join(change["takenBack"] for change in output["undone"]) + "."
    app = output["mini-app"]
    if "result" not in output:
        return f"Nothing was saved in {app}."
    content = output["result"].get("structuredContent") or {}
    if "records" not in content:
        texts = [part.get("text", "") for part in output["result"].get("content", [])]
        return f"In {app}: {' '.join(texts)}"
    if not content["records"]:
        return f"I found nothing in {app}."
    item = content["records"][0]
    verb = said.strip().split(" ")[0].lower()
    if verb in ("change", "delete"):
        name = tool.replace("__find-", f"__{verb}-")
        schema = next((t for t in tools if t["name"] == name), None)
        if schema is None:
            return f"I'm not allowed to {verb} that."
        new = {}
        if verb == "change":
            new = fill(schema, said.rsplit(" to ", 1)[-1], only_numbers=True)
        return Call(name, {"_id": item["id"], "_version": item["version"], **new})
    values = ", ".join(str(value) for value in item["data"].values())
    more = len(content["records"]) - 1
    return f"In {app} I found {values}." + (f" There are {more} more." if more else "")


def pick(tools: list[dict[str, Any]], word: str) -> dict[str, Any] | None:
    return next((t for t in tools if t["name"].split("__", 1)[1].startswith(word)), None)


def fill(tool: dict[str, Any], what: str, only_numbers: bool = False) -> dict[str, Any]:
    """The number goes into the first number field, and the other words into the first text field."""
    parts = re.split(r"\s+(?:with (?:a|an)|as)\s+|\s+(?=\d+(?:\.\d+)?$)", what.strip())
    number = to_number(parts[-1])
    text = parts[0] if number is None or len(parts) > 1 else ""
    values: dict[str, Any] = {}
    for name, schema in tool["parameters"].get("properties", {}).items():
        if name.startswith("_"):
            continue
        if schema.get("type") in ("number", "integer") and number is not None:
            values[name], number = number, None
        elif schema.get("type") == "string" and text and not only_numbers:
            values[name], text = text, ""
    return values


def for_day(tool: dict[str, Any], day: str, what: str) -> dict[str, Any]:
    """The day goes into the first date field, and the word into the first list of choices that has it."""
    values: dict[str, Any] = {}
    for name, schema in tool["parameters"].get("properties", {}).items():
        choice = next((c for c in schema.get("enum", []) if str(c).lower() == what.strip().lower()), None)
        if schema.get("format") == "date":
            values.setdefault(name, day)
        elif choice is not None:
            values.setdefault(name, choice)
    return values


def to_number(word: str) -> float | int | None:
    if word.lower() in NUMBERS:
        return NUMBERS[word.lower()]
    try:
        return int(word)
    except ValueError:
        try:
            return float(word)
        except ValueError:
            return None


def search(tool: dict[str, Any], what: str, today: date) -> dict[str, Any]:
    fields = tool["parameters"]["properties"]
    if day := day_in(what, today):
        dated = next((name for name, schema in fields.items() if schema.get("format") == "date"), None)
        if dated:
            return {dated: day}
    field = next((name for name in fields if name.endswith("-contains")), None)
    return {field: what} if field else {}
