"""Pretends to speak: a soft hum that lasts as long as the sentence would. The words appear on the phone."""

import array
import math

from livekit.agents import APIConnectOptions, tts, utils
from livekit.agents.types import DEFAULT_API_CONNECT_OPTIONS

RATE = 24_000
SECONDS_PER_CHARACTER = 0.045


class ScriptedSpeaking(tts.TTS):
    def __init__(self, seconds_per_character: float = SECONDS_PER_CHARACTER):
        super().__init__(capabilities=tts.TTSCapabilities(streaming=False), sample_rate=RATE, num_channels=1)
        self.seconds_per_character = seconds_per_character

    def synthesize(self, text: str, *, conn_options: APIConnectOptions = DEFAULT_API_CONNECT_OPTIONS):
        return _Hum(tts=self, input_text=text, conn_options=conn_options)


class _Hum(tts.ChunkedStream):
    async def _run(self, output_emitter: tts.AudioEmitter) -> None:
        output_emitter.initialize(
            request_id=utils.shortuuid(), sample_rate=RATE, num_channels=1, mime_type="audio/pcm"
        )
        output_emitter.push(hum(len(self.input_text) * self._tts.seconds_per_character))


def hum(seconds: float) -> bytes:
    """Rises and falls about four times a second, like syllables."""
    step = 2 * math.pi / RATE
    return array.array(
        "h",
        (
            int(1200 * math.sin(180 * step * i) * abs(math.sin(2 * step * i)))
            for i in range(int(seconds * RATE))
        ),
    ).tobytes()
