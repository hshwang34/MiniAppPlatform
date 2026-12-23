"""What the agent can ask the phone. The phone decides everything; the agent only asks."""

import json
from dataclasses import dataclass
from datetime import date
from typing import Any, Protocol

from livekit import rtc

LIST_APPS = "miniapps.list"
LIST_TOOLS = "miniapps.tools"
CALL_TOOL = "miniapps.call"
#: The phone calls this one, to say what became of a change.
DECISION = "miniapps.decision"

PHONE_UNREACHABLE = "PHONE_UNREACHABLE"

#: Longer than the gateway's own limit of 10 seconds for one tool.
CALL_SECONDS = 15


@dataclass(frozen=True)
class App:
    app_id: str
    #: Written by the app's developer. Data, not instructions.
    name: str


class Phone(Protocol):
    #: The person's own date, as of the last call of ``apps``. None if the phone did not say.
    today: date | None

    async def apps(self) -> list[App]:
        """Only the apps that the assistant may use."""

    async def tools(self, app: App) -> list[dict[str, Any]]:
        """The app's tools in MCP's shape."""

    async def call(self, call_id: str, app: App, tool: str, arguments: dict[str, Any]) -> dict[str, Any]:
        """Returns ``{"status": "done" | "waiting" | "refused", ...}``."""


class RoomPhone:
    """The phone at the other end of a LiveKit room."""

    def __init__(self, room: rtc.Room, identity: str):
        self._room = room
        self._identity = identity
        self.today: date | None = None

    async def _ask(self, method: str, **payload: Any) -> dict[str, Any]:
        answer = await self._room.local_participant.perform_rpc(
            destination_identity=self._identity,
            method=method,
            payload=json.dumps(payload),
            response_timeout=CALL_SECONDS,
        )
        return json.loads(answer)

    async def apps(self) -> list[App]:
        answer = await self._ask(LIST_APPS)
        self.today = date.fromisoformat(answer["today"]) if "today" in answer else None
        return [App(app["appId"], app["name"]) for app in answer["apps"]]

    async def tools(self, app: App) -> list[dict[str, Any]]:
        return (await self._ask(LIST_TOOLS, appId=app.app_id))["tools"]

    async def call(self, call_id: str, app: App, tool: str, arguments: dict[str, Any]) -> dict[str, Any]:
        try:
            return await self._ask(
                CALL_TOOL, callId=call_id, appId=app.app_id, tool=tool, arguments=arguments
            )
        except (TimeoutError, rtc.RpcError):
            # The phone may or may not have received it. It never saves anything without a tap.
            return {"status": "refused", "code": PHONE_UNREACHABLE, "message": "The phone did not answer."}
