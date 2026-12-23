"""Real voices: Deepgram hears and speaks, Claude thinks. This costs money and has never been run.

Needs `uv sync --extra live`, VOICES=live, DEEPGRAM_API_KEY and ANTHROPIC_API_KEY. The keys stay on the computer
that runs the agent. What the person says and what the tools return is sent to both services.
"""

import importlib
import os
from dataclasses import dataclass, field

from livekit.agents import llm, stt, tts

from .claude import Budget, Claude


@dataclass(frozen=True)
class LiveVoices:
    claude: Claude
    deepgram_key: str = field(repr=False)
    hears = True

    @classmethod
    def from_environment(cls) -> "LiveVoices":
        if not os.environ.get("DEEPGRAM_API_KEY"):
            raise SystemExit("VOICES=live needs DEEPGRAM_API_KEY.")
        # On the main thread, for the same reason as in claude.py.
        importlib.import_module("livekit.plugins.deepgram")
        return cls(Claude.from_environment(), os.environ["DEEPGRAM_API_KEY"])

    @property
    def budget(self) -> Budget:
        return self.claude.budget

    def hearing(self) -> stt.STT:
        from livekit.plugins import deepgram

        # Flux also decides when the person has finished, which is why no separate model is needed for that.
        return deepgram.STTv2(model="flux-general-en", api_key=self.deepgram_key, mip_opt_out=True)

    def thinking(self) -> llm.LLM:
        return self.claude.thinking()

    def speaking(self) -> tts.TTS:
        from livekit.plugins import deepgram

        return deepgram.TTS(model="aura-2-andromeda-en", api_key=self.deepgram_key, mip_opt_out=True)
