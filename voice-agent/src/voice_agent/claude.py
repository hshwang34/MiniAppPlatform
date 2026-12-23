"""Claude thinks. This costs money, so each run has a fixed number of requests that it can send."""

import importlib
import importlib.util
import os
import threading
from collections.abc import Mapping
from dataclasses import dataclass, field
from typing import TYPE_CHECKING

from livekit.agents import llm
from livekit.agents.metrics import LLMMetrics

if TYPE_CHECKING:
    import httpx2

MAX_REQUESTS = 60


class LimitReached(Exception):
    """No more requests may be sent in this run."""


@dataclass
class Budget:
    """Shared by every conversation of one run. Retries count too, because they also cost money."""

    limit: int = MAX_REQUESTS
    requests: int = 0
    read: int = 0
    from_cache: int = 0
    written: int = 0
    _lock: threading.Lock = field(default_factory=threading.Lock, repr=False)

    @property
    def used_up(self) -> bool:
        return self.requests >= self.limit

    async def before_request(self, request: "httpx2.Request") -> None:
        if request.method == "GET":
            # Opens the connection early by listing the models, which is free.
            return
        with self._lock:
            if self.used_up:
                raise LimitReached(f"The limit of {self.limit} requests to Claude is used up.")
            self.requests += 1

    def count(self, used: LLMMetrics) -> None:
        with self._lock:
            self.read += used.prompt_tokens
            self.from_cache += used.prompt_cached_tokens
            self.written += used.completion_tokens

    def __str__(self) -> str:
        return (
            f"Claude: {self.requests} of {self.limit} requests, {self.read:,} tokens read "
            f"({self.from_cache:,} of them from the cache), {self.written:,} tokens written."
        )


@dataclass(frozen=True)
class Claude:
    key: str = field(repr=False)
    budget: Budget
    #: The fastest Claude model. Whether it is careful enough with tools has to be measured.
    model: str = "claude-haiku-5-5"
    address: str | None = None

    @classmethod
    def from_environment(cls, settings: Mapping[str, str] = os.environ) -> "Claude":
        if not settings.get("ANTHROPIC_API_KEY"):
            raise SystemExit("Claude needs ANTHROPIC_API_KEY.")
        if importlib.util.find_spec("anthropic") is None:
            raise SystemExit("Claude needs one more package. Run: uv sync --extra typed")
        # Only the main thread may load it, and each conversation runs in a thread of its own.
        importlib.import_module("livekit.plugins.anthropic")
        limit = settings.get("MAX_MODEL_REQUESTS") or str(MAX_REQUESTS)
        if not limit.isdecimal() or int(limit) == 0:
            raise SystemExit(f"MAX_MODEL_REQUESTS must be a whole number above 0, not {limit!r}.")
        return cls(
            settings["ANTHROPIC_API_KEY"], Budget(int(limit)), settings.get("CLAUDE_MODEL") or cls.model
        )

    def thinking(self) -> llm.LLM:
        import anthropic
        import httpx2
        from livekit.plugins.anthropic import LLM

        claude = LLM(
            model=self.model,
            api_key=self.key,
            client=anthropic.AsyncClient(
                api_key=self.key,
                base_url=self.address,
                # livekit-agents retries by itself.
                max_retries=0,
                http_client=httpx2.AsyncClient(
                    timeout=httpx2.Timeout(5, read=30),
                    # The last step before a request leaves, so nothing can get past the limit.
                    event_hooks={"request": [self.budget.before_request]},
                ),
            ),
            effort="low",
            caching="ephemeral",
            # Thinking counts too, and a tool call that is cut off fails.
            max_tokens=4000,
            parallel_tool_calls=False,
            # The schemas come from the platform and use keywords that strict mode does not take.
            _strict_tool_schema=False,
        )
        claude.on("metrics_collected", self.budget.count)
        return claude
