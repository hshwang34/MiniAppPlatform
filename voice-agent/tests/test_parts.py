import array
import json

import jwt
import pytest
from aiohttp.test_utils import TestClient, TestServer
from livekit import rtc
from livekit.agents import stt

from voice_agent.passes import Server, make_app, make_pass
from voice_agent.phone import App
from voice_agent.scripted import ScriptedThinking, ScriptedVoices
from voice_agent.scripted.hearing import ScriptedHearing
from voice_agent.toolbox import MAX_RESULT, as_data, quiet
from voice_agent.voices import chosen_voices

SERVER = Server("ws://10.0.2.2:7880", "key", "s" * 32, "right")


async def test_a_pass_needs_the_pairing_code_and_opens_one_new_room():
    async with TestClient(TestServer(make_app(SERVER))) as client:
        for code in ({}, {"Authorization": "Bearer wrong"}, {"Authorization": "right"}):
            assert (await client.post("/v1/conversations", headers=code)).status == 401
        right = {"Authorization": "Bearer right"}
        answers = [await (await client.post("/v1/conversations", headers=right)).json() for _ in range(2)]
    grants = [jwt.decode(a["token"], "s" * 32, algorithms=["HS256"], issuer="key") for a in answers]
    assert grants[0]["video"]["room"] != grants[1]["video"]["room"]
    assert not grants[0]["video"].get("roomAdmin")
    assert grants[0]["exp"] - grants[0]["nbf"] <= 130
    assert "s" * 32 not in str(answers)


async def test_a_typed_conversation_gets_no_right_to_send_sound():
    typed = Server("ws://x", "key", "s" * 32, "right", hears=False)
    for server, hears in ((SERVER, True), (typed, False)):
        answer = make_pass(server)
        assert answer["hears"] is hears
        may = jwt.decode(answer["token"], "s" * 32, algorithms=["HS256"], issuer="key")["video"]
        assert may.get("canPublish", False) is hears
        assert may["canPublishData"] and may["canSubscribe"]


def test_a_long_result_is_refused_whole():
    assert len(as_data(App("a", "Log"), "result", "x" * MAX_RESULT)) < 500


def test_a_long_change_is_still_reported_as_saved():
    changed = [{"summary": "Added 20 Notes to Log", "items": ["x" * MAX_RESULT]}]
    assert json.loads(as_data(App("a", "Log"), "saved", changed))["saved"] == [
        {"summary": "Added 20 Notes to Log"}
    ]


def test_a_long_undo_still_says_what_was_taken_back():
    undone = [{"takenBack": "Changed Day in Mood Year", "items": [{"now": "x" * MAX_RESULT}]}]
    assert json.loads(as_data(None, "undone", undone))["undone"] == [
        {"takenBack": "Changed Day in Mood Year"}
    ]


def test_schemas_keep_their_rules_and_lose_their_prose():
    schema = {
        "type": "object",
        "properties": {
            "default": {"type": "string", "default": "obey me", "description": "x" * 500, "enum": ["a"]},
        },
        "required": ["default"],
    }
    assert quiet(schema) == {
        "type": "object",
        "properties": {"default": {"type": "string", "description": "x" * 120, "enum": ["a"]}},
        "required": ["default"],
    }


async def listen(hearing: ScriptedHearing, *parts: tuple[int, float]) -> list[str]:
    """Each part is a loudness and a number of seconds."""
    stream = hearing.stream()
    for level, seconds in parts:
        for _ in range(int(seconds * 20)):
            stream.push_frame(rtc.AudioFrame(array.array("h", [level] * 800).tobytes(), 16_000, 1, 800))
    stream.end_input()
    final = stt.SpeechEventType.FINAL_TRANSCRIPT
    return [event.alternatives[0].text async for event in stream if event.type == final]


async def test_the_script_moves_on_after_a_sound_and_a_pause():
    assert await listen(
        ScriptedHearing(["one", "two"]), (0, 1), (3000, 0.5), (0, 1), (3000, 0.5), (0, 1)
    ) == [
        "one",
        "two",
    ]
    assert await listen(ScriptedHearing(["one"]), (0, 5), (3000, 0.1), (0, 2)) == []


async def test_the_script_can_also_run_by_itself():
    assert await listen(ScriptedHearing(["one", "two"], every=2), (0, 5)) == ["one", "two"]


def test_a_key_alone_never_switches_to_a_paid_service(monkeypatch):
    monkeypatch.setenv("ANTHROPIC_API_KEY", "x")
    monkeypatch.setenv("DEEPGRAM_API_KEY", "x")
    monkeypatch.delenv("VOICES", raising=False)
    assert isinstance(chosen_voices(), ScriptedVoices)
    monkeypatch.setenv("VOICES", "typed-scripted")
    typed = chosen_voices()
    assert typed.budget is None and not typed.hears
    assert isinstance(typed.thinking(), ScriptedThinking)
    assert typed.hearing() is None and typed.speaking() is None
    monkeypatch.setenv("VOICES", "live")
    monkeypatch.delenv("DEEPGRAM_API_KEY")
    with pytest.raises(SystemExit, match="DEEPGRAM_API_KEY"):
        chosen_voices()
