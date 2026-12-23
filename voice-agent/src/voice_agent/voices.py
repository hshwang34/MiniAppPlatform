"""Which services hear, think and speak. LiveKit's own base classes are the interfaces between them."""

import os
from collections.abc import Callable
from dataclasses import dataclass
from typing import Protocol

from livekit.agents import llm, stt, tts

from .claude import Budget, Claude


class Voices(Protocol):
    #: Without hearing, the phone never opens its microphone.
    hears: bool
    #: What was spent, or None if this is free.
    budget: Budget | None

    def hearing(self) -> stt.STT | None: ...
    def thinking(self) -> llm.LLM: ...
    def speaking(self) -> tts.TTS | None: ...


@dataclass(frozen=True)
class Typed:
    """Only text, in both directions."""

    think: Callable[[], llm.LLM]
    budget: Budget | None = None
    hears = False

    def hearing(self) -> None:
        return None

    def thinking(self) -> llm.LLM:
        return self.think()

    def speaking(self) -> None:
        return None


CHOICES = ("scripted", "typed-scripted", "typed", "live")


def chosen_voices() -> Voices:
    """Scripted, unless VOICES says otherwise. A key that happens to be set never switches to a paid service."""
    choice = os.environ.get("VOICES", "scripted")
    match choice:
        case "scripted":
            from .scripted import ScriptedVoices

            return ScriptedVoices.from_environment()
        case "typed-scripted":
            from .scripted import ScriptedThinking

            return Typed(ScriptedThinking)
        case "typed":
            claude = Claude.from_environment()
            return Typed(claude.thinking, claude.budget)
        case "live":
            from .live import LiveVoices

            return LiveVoices.from_environment()
    raise SystemExit(f"VOICES must be one of {', '.join(CHOICES)}, not {choice!r}.")
