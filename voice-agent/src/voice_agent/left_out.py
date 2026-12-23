"""Stands in for two packages that livekit-agents imports but this agent never uses.

They are left out because of their licences, see pyproject.toml. Importing them works, so that livekit-agents
starts. Using them fails with a clear message. Import this module before anything from ``livekit.agents``.
"""

import os
import sys
from importlib.util import find_spec
from types import ModuleType

import livekit


class LeftOut:
    def __init__(self, *_args, **_kwargs):
        raise RuntimeError(
            "This part of livekit-agents is left out of this project. See voice-agent/README.md."
        )


class _Module(ModuleType):
    __path__ = ()

    def __getattr__(self, name: str):
        if name.startswith("__"):
            raise AttributeError(name)
        return LeftOut


def _stand_in(name: str) -> ModuleType:
    module = _Module(name)
    sys.modules[name] = module
    return module


if "av" not in sys.modules:
    for name in ("av", "livekit.local_inference"):
        if find_spec(name) is not None:
            raise RuntimeError(
                f"{name} is installed, but its licence does not fit this project. Run: uv sync"
            )
    _av = _stand_in("av")
    for part in ("container", "audio", "audio.resampler", "audio.frame", "error"):
        setattr(_av, part.split(".")[0], _stand_in(f"av.{part}"))
    _models = _stand_in("livekit.local_inference")
    _models.VAD_WINDOW_SAMPLES = 512
    _models.EOT_MAX_SAMPLES = 0
    _models.EOT_THRESHOLDS = {"en": 1.0}
    livekit.local_inference = _models
    # Otherwise a worker loads those models before its first conversation.
    os.environ["LIVEKIT_AGENTS_PRELOAD_LOCAL_INFERENCE"] = "0"
