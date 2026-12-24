"""What every search gives back, so that searches can be compared, combined and explained."""

from collections.abc import Callable
from dataclasses import dataclass, field


@dataclass
class Hit:
    tool: str
    score: float
    why: list[str] = field(default_factory=list)  # the step-by-step record: what gave this tool its points


@dataclass(frozen=True)
class Asked:
    """One request: what the person said now, and the turns before it, oldest first, as in the test set."""

    said: str
    before: tuple[dict, ...] = ()

    def said_before(self) -> list[str]:
        """What the person said earlier, newest first."""
        return [turn["person"] for turn in reversed(self.before) if "person" in turn]

    def called_before(self) -> list[str]:
        """The tools the assistant used earlier, newest first."""
        return [turn["call"]["tool"] for turn in reversed(self.before) if "call" in turn]


# A search takes the request and the tools it may consider, and returns hits, best first.
Search = Callable[[Asked, set[str]], list[Hit]]


def best_first(hits: list[Hit]) -> list[Hit]:
    return sorted(hits, key=lambda hit: (-hit.score, hit.tool))
