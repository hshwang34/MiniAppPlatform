"""Real voices: Deepgram hears and speaks, Claude thinks. This costs money and has never been run.

Needs `uv sync --extra live`, VOICES=live, DEEPGRAM_API_KEY and ANTHROPIC_API_KEY. The keys stay on the computer
that runs the agent. What the person says and what the tools return is sent to both services.
"""

import os
from dataclasses import dataclass

from livekit.agents import llm, stt, tts


@dataclass(frozen=True)
class LiveVoices:
    anthropic_key: str
    deepgram_key: str
    #: The fastest Claude model. Whether it is careful enough with tools has to be measured.
    model: str = "claude-haiku-5-5"

    @classmethod
    def from_environment(cls) -> "LiveVoices":
        missing = [name for name in ("ANTHROPIC_API_KEY", "DEEPGRAM_API_KEY") if not os.environ.get(name)]
        if missing:
            raise SystemExit(f"VOICES=live needs {' and '.join(missing)}.")
        return cls(
            os.environ["ANTHROPIC_API_KEY"],
            os.environ["DEEPGRAM_API_KEY"],
            os.environ.get("CLAUDE_MODEL", cls.model),
        )

    def hearing(self) -> stt.STT:
        from livekit.plugins import deepgram

        # Flux also decides when the person has finished, which is why no separate model is needed for that.
        return deepgram.STTv2(model="flux-general-en", api_key=self.deepgram_key, mip_opt_out=True)

    def thinking(self) -> llm.LLM:
        from livekit.plugins import anthropic

        return anthropic.LLM(
            model=self.model,
            api_key=self.anthropic_key,
            effort="low",
            caching="ephemeral",
            max_tokens=1000,
            parallel_tool_calls=False,
            # The schemas come from the platform and use keywords that strict mode does not take.
            _strict_tool_schema=False,
        )

    def speaking(self) -> tts.TTS:
        from livekit.plugins import deepgram

        return deepgram.TTS(model="aura-2-andromeda-en", api_key=self.deepgram_key, mip_opt_out=True)
