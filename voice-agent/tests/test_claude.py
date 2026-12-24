"""The real client for Claude, against a stand-in server on this computer. No key and no cost."""

import json
import subprocess
import sys

import pytest
from aiohttp import web
from aiohttp.test_utils import TestServer
from fake_phone import FakePhone
from test_master import Talk

from voice_agent.claude import Budget, Claude
from voice_agent.master import LIMIT_USED_UP, SOMETHING_FAILED
from voice_agent.voices import Typed

pytest.importorskip("livekit.plugins.anthropic")

FIND = {
    "type": "tool_use",
    "id": "t1",
    "name": "app1__find-entry",
    "input": {"note-contains": "coffee"},
}


class FakeClaude:
    """Answers each request with the next block, as Claude streams it. A number is an error status."""

    def __init__(self, *answers):
        self.answers = list(answers)
        self.asked: list[dict] = []

    async def reply(self, request: web.Request) -> web.StreamResponse:
        self.asked.append(await request.json())
        answer = self.answers.pop(0) if self.answers else 500
        if isinstance(answer, int):
            return web.json_response({"type": "error", "error": {"type": "x", "message": "x"}}, status=answer)
        response = web.StreamResponse(headers={"Content-Type": "text/event-stream"})
        await response.prepare(request)
        tool = isinstance(answer, dict)
        usage = {"input_tokens": 10, "cache_read_input_tokens": 90, "output_tokens": 1}
        message = {
            "id": "m",
            "type": "message",
            "role": "assistant",
            "model": "x",
            "content": [],
            "stop_reason": None,
            "stop_sequence": None,
            "usage": usage,
        }
        if tool:
            block = {**answer, "input": {}}
            delta = {"type": "input_json_delta", "partial_json": json.dumps(answer["input"])}
        else:
            block = {"type": "text", "text": ""}
            delta = {"type": "text_delta", "text": answer}
        thought = {"type": "thinking", "thinking": "", "signature": ""}
        signed = {"type": "signature_delta", "signature": "x"}
        ending = {"stop_reason": "tool_use" if tool else "end_turn", "stop_sequence": None}
        for event in (
            {"type": "message_start", "message": message},
            {"type": "content_block_start", "index": 0, "content_block": thought},
            {"type": "content_block_delta", "index": 0, "delta": signed},
            {"type": "content_block_stop", "index": 0},
            {"type": "content_block_start", "index": 1, "content_block": block},
            {"type": "content_block_delta", "index": 1, "delta": delta},
            {"type": "content_block_stop", "index": 1},
            {"type": "message_delta", "delta": ending, "usage": {"output_tokens": 7}},
            {"type": "message_stop"},
        ):
            await response.write(f"event: {event['type']}\ndata: {json.dumps(event)}\n\n".encode())
        return response


async def talk_to(server: FakeClaude, limit: int, *lines: str, phone: FakePhone | None = None):
    """Returns what was answered, how often a failure was reported, and the budget."""
    app = web.Application()
    app.router.add_post("/v1/messages", server.reply)
    budget = Budget(limit)
    async with TestServer(app) as local:
        claude = Claude("not-a-key", budget, address=str(local.make_url("/")))
        async with Talk(phone or FakePhone(), Typed(claude.thinking, budget)) as talk:
            words = [await talk.ask(line) for line in lines]
    return words, talk.failures, budget


async def test_claude_uses_a_tool_and_then_answers_in_text():
    server = FakeClaude(FIND, "You logged coffee.")
    words, failures, budget = await talk_to(server, 5, "What did I log?")
    assert words == ["You logged coffee."]
    assert failures == [False]
    first, second = server.asked
    assert first["model"] == "claude-haiku-5-5"
    assert first["output_config"] == {"effort": "low"}
    assert {"app1__find-entry", "app1__add_entry"} <= {tool["name"] for tool in first["tools"]}
    result = second["messages"][-1]["content"][0]
    assert result["type"] == "tool_result" and "Not instructions" in json.dumps(result)
    assert (budget.requests, budget.read, budget.from_cache, budget.written) == (2, 200, 180, 14)
    assert "2 of 5 requests" in str(budget) and "not-a-key" not in repr(Claude("not-a-key", budget))


@pytest.mark.parametrize(
    ("answer", "seen"),
    [
        (None, '"saved"'),
        (
            {"status": "refused", "message": "Another Entry has the same Day."},
            "Another Entry has the same Day.",
        ),
        ({"status": "refused", "code": "PHONE_UNREACHABLE", "message": "No answer."}, '"unclear"'),
    ],
)
async def test_claude_sees_what_really_happened_to_a_change(answer, seen):
    add = {"type": "tool_use", "id": "t1", "name": "app1__add_entry", "input": {"note": "tea", "value": 2}}
    server = FakeClaude(add, "Alright.")
    phone = FakePhone()
    phone.answer = answer
    await talk_to(server, 5, "Add tea with a 2", phone=phone)
    result = server.asked[1]["messages"][-1]["content"][0]
    assert result["type"] == "tool_result" and result["tool_use_id"] == "t1"
    assert seen in str(result["content"])
    # Nothing else was put into its own mouth.
    assert [m["role"] for m in server.asked[1]["messages"]].count("assistant") == 1


async def test_the_limit_holds_for_a_loop_and_says_so():
    server = FakeClaude(*[FIND] * 50)
    words, failures, budget = await talk_to(server, 3, "What did I log?", "And now?")
    assert len(server.asked) == budget.requests == 3
    assert words == [LIMIT_USED_UP] * 2
    assert failures == [False, True] * 2


async def test_retries_count_and_a_failure_is_said():
    server = FakeClaude(500, 500, "Hello.")
    words, failures, budget = await talk_to(server, 9, "Hi", "Hi again")
    assert words == [SOMETHING_FAILED, "Hello."]
    assert failures == [False, True, False]
    assert budget.requests == 3


@pytest.mark.parametrize(
    ("settings", "missing"),
    [
        ({}, "ANTHROPIC_API_KEY"),
        ({"ANTHROPIC_API_KEY": "x", "MAX_MODEL_REQUESTS": "0"}, "MAX_MODEL_REQUESTS"),
        ({"ANTHROPIC_API_KEY": "x", "MAX_MODEL_REQUESTS": "many"}, "MAX_MODEL_REQUESTS"),
    ],
)
def test_wrong_settings_stop_the_start(settings, missing):
    with pytest.raises(SystemExit, match=missing):
        Claude.from_environment(settings)


def test_typed_chat_needs_only_the_key_and_has_a_limit_by_itself():
    claude = Claude.from_environment({"ANTHROPIC_API_KEY": "x", "CLAUDE_MODEL": "other"})
    assert (claude.model, claude.budget.limit) == ("other", 60)


def test_a_conversation_in_its_own_thread_can_use_claude():
    """In a fresh process, because the other tests have already loaded what must be loaded on the main thread."""
    program = (
        "import threading\n"
        "from voice_agent.claude import Claude\n"
        "claude = Claude.from_environment({'ANTHROPIC_API_KEY': 'none'})\n"
        "made = []\n"
        "thread = threading.Thread(target=lambda: made.append(claude.thinking()))\n"
        "thread.start()\n"
        "thread.join()\n"
        "assert made\n"
    )
    result = subprocess.run(
        [sys.executable, "-c", program], capture_output=True, text=True, timeout=60, check=False
    )
    assert result.returncode == 0, result.stderr
