"""Pretends to think: a few fixed sentence patterns choose a tool from whatever the phone offers.

It knows no app by name. It reads the same tool list, sends the same calls and gets the same wrapped results
as a real model, so everything around it is tested for real.
"""

import json
import re
from dataclasses import dataclass
from datetime import date, timedelta
from typing import Any
from uuid import uuid4

from livekit.agents import APIConnectOptions, llm
from livekit.agents.types import DEFAULT_API_CONNECT_OPTIONS, NOT_GIVEN

HELP = (
    "I'm a practice voice. Try: what did I log last, find tea, add tea with a 2, change tea to 3, delete tea, "
    "how many, or set today to good."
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
    last = chat_ctx.items[-1]
    if last.type == "function_call_output":
        return after_result(said, last.name, json.loads(last.output), tools)
    if not tools:
        return NO_TOOLS
    return first_step(*for_named_app(said, tools))


def for_named_app(said: str, tools: list[dict[str, Any]]) -> tuple[str, list[dict[str, Any]]]:
    """When the sentence names one of the apps, only that app's tools count, and its name is taken out."""
    for tool in tools:
        app = json.loads(tool["description"][tool["description"].index("{") :])["mini-app"]
        named = re.compile(rf"\s*\b(?:in|to|from) {re.escape(app)}\b", re.IGNORECASE)
        if named.search(said):
            start = tool["name"].split("__", 1)[0] + "__"
            return named.sub("", said), [t for t in tools if t["name"].startswith(start)]
    return said, tools


def first_step(said: str, tools: list[dict[str, Any]]) -> Call | str:
    words = said.strip().rstrip(".?!")
    if re.search(r"\b(last|latest|newest)\b", words, re.IGNORECASE):
        tool = pick(tools, "latest") or pick(tools, "find")
        return Call(tool["name"], {}) if tool else HELP
    if re.match(r"how many\b|count\b", words, re.IGNORECASE):
        tool = pick(tools, "count")
        return Call(tool["name"], {}) if tool else "I can't count that."
    if found := re.match(r"(?:set|mark) (?P<day>\S+) (?:to|as) (?P<what>.+)", words, re.IGNORECASE):
        tool = pick(tools, "set")
        return Call(tool["name"], for_day(tool, found["day"], found["what"])) if tool else "I can't set that."
    if found := re.match(r"(?:please )?add (?P<what>.+)", words, re.IGNORECASE):
        tool = pick(tools, "add")
        return Call(tool["name"], fill(tool, found["what"])) if tool else "I can't add anything there."
    if found := re.match(r"(?:find|show|change|delete) (?P<what>.+?)(?: to .+)?$", words, re.IGNORECASE):
        tool = pick(tools, "find")
        return Call(tool["name"], search(tool, found["what"])) if tool else "I can't look that up."
    return HELP


def after_result(said: str, tool: str, output: dict[str, Any], tools: list[dict[str, Any]]) -> Call | str:
    app = output["mini-app"]
    if "refused" in output:
        return output["refused"]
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
    days = {"today": date.today(), "yesterday": date.today() - timedelta(days=1)}
    values: dict[str, Any] = {}
    for name, schema in tool["parameters"].get("properties", {}).items():
        choice = next((c for c in schema.get("enum", []) if str(c).lower() == what.strip().lower()), None)
        if schema.get("format") == "date":
            values.setdefault(name, str(days.get(day.lower(), day)))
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


def search(tool: dict[str, Any], what: str) -> dict[str, Any]:
    field = next((name for name in tool["parameters"]["properties"] if name.endswith("-contains")), None)
    return {field: what} if field else {}
