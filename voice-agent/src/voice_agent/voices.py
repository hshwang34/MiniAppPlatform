"""Which services hear, think and speak. LiveKit's own base classes are the interfaces between them."""

import os
from typing import Protocol

from livekit.agents import llm, stt, tts


class Voices(Protocol):
    def hearing(self) -> stt.STT: ...
    def thinking(self) -> llm.LLM: ...
    def speaking(self) -> tts.TTS: ...


def chosen_voices() -> Voices:
    """Scripted, unless VOICES=live. A key that happens to be set never switches to a paid service."""
    choice = os.environ.get("VOICES", "scripted")
    if choice == "scripted":
        from .scripted import ScriptedVoices

        return ScriptedVoices.from_environment()
    if choice == "live":
        from .live import LiveVoices

        return LiveVoices.from_environment()
    raise SystemExit(f"VOICES must be scripted or live, not {choice!r}.")
