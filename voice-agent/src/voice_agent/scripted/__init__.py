"""Stand-ins for hearing, thinking and speaking. They need no key, no network and no cost."""

import os
from dataclasses import dataclass, field

from .hearing import ScriptedHearing
from .speaking import SECONDS_PER_CHARACTER, ScriptedSpeaking
from .thinking import ScriptedThinking

DEFAULT_LINES = ["What did I log last?", "Add green tea with a 2"]


@dataclass
class ScriptedVoices:
    lines: list[str] = field(default_factory=lambda: list(DEFAULT_LINES))
    #: Seconds of listening before the next line. None waits until it hears a sound.
    every: float | None = None
    seconds_per_character: float = SECONDS_PER_CHARACTER
    hears = True
    budget = None

    @classmethod
    def from_environment(cls) -> "ScriptedVoices":
        """SCRIPT holds the lines, separated by |. SCRIPT_EVERY is a number of seconds."""
        script = os.environ.get("SCRIPT")
        every = os.environ.get("SCRIPT_EVERY")
        return cls(script.split("|") if script else list(DEFAULT_LINES), float(every) if every else None)

    def hearing(self) -> ScriptedHearing:
        return ScriptedHearing(self.lines, self.every)

    def thinking(self) -> ScriptedThinking:
        return ScriptedThinking()

    def speaking(self) -> ScriptedSpeaking:
        return ScriptedSpeaking(self.seconds_per_character)
