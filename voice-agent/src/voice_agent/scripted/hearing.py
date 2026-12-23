"""Pretends to understand speech: any sound, followed by quiet, becomes the next line of a script."""

import array
import math

from livekit import rtc
from livekit.agents import APIConnectOptions, stt
from livekit.agents.types import DEFAULT_API_CONNECT_OPTIONS, NOT_GIVEN

LOUD = 500  # Of 32,767. Speech was about 120 to 200 in a quiet emulator, and is far louder on a phone.
MIN_SOUND_SECONDS = 0.2
QUIET_SECONDS = 0.7


class ScriptedHearing(stt.STT):
    def __init__(self, lines: list[str], every: float | None = None, loud: int = LOUD):
        super().__init__(capabilities=stt.STTCapabilities(streaming=True, interim_results=True))
        self.lines = list(lines)
        self.every = every
        self.loud = loud

    async def _recognize_impl(self, buffer, *, language=NOT_GIVEN, conn_options):
        raise NotImplementedError("The script only works while listening.")

    def stream(self, *, language=NOT_GIVEN, conn_options: APIConnectOptions = DEFAULT_API_CONNECT_OPTIONS):
        return _Stream(stt=self, conn_options=conn_options)


class _Stream(stt.RecognizeStream):
    async def _run(self) -> None:
        script: ScriptedHearing = self._stt
        heard = sound = quiet = 0.0
        async for frame in self._input_ch:
            if not isinstance(frame, rtc.AudioFrame) or not script.lines:
                continue
            heard += frame.duration
            if loudness(frame) >= script.loud:
                if not sound:
                    self._say(stt.SpeechEventType.START_OF_SPEECH)
                sound += frame.duration
                quiet = 0.0
                if sound >= MIN_SOUND_SECONDS:
                    words = script.lines[0].split()
                    self._say(stt.SpeechEventType.INTERIM_TRANSCRIPT, " ".join(words[: len(words) // 2 + 1]))
            elif sound:
                quiet += frame.duration
            timed = script.every is not None and heard >= script.every
            if timed or (sound >= MIN_SOUND_SECONDS and quiet >= QUIET_SECONDS):
                if not sound:
                    self._say(stt.SpeechEventType.START_OF_SPEECH)
                self._say(stt.SpeechEventType.FINAL_TRANSCRIPT, script.lines.pop(0))
                self._say(stt.SpeechEventType.END_OF_SPEECH)
                heard = sound = quiet = 0.0
            elif quiet >= QUIET_SECONDS:
                self._say(stt.SpeechEventType.END_OF_SPEECH)
                sound = quiet = 0.0

    def _say(self, kind: stt.SpeechEventType, text: str | None = None) -> None:
        words = [stt.SpeechData(language="en", text=text)] if text is not None else []
        self._event_ch.send_nowait(stt.SpeechEvent(type=kind, alternatives=words))


def loudness(frame: rtc.AudioFrame) -> float:
    samples = array.array("h", bytes(frame.data))
    return math.sqrt(sum(s * s for s in samples) / len(samples)) if samples else 0.0
