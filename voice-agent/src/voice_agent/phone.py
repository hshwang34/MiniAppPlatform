"""What the agent can ask the phone. The phone decides everything; the agent only asks."""

import json
from dataclasses import dataclass
from datetime import date
from typing import Any, Protocol

from livekit import rtc

LIST_APPS = "miniapps.list"
LIST_TOOLS = "miniapps.tools"
CALL_TOOL = "miniapps.call"
UNDO_LAST = "miniapps.undo"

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

    async def call(self, request_id: str, app: App, tool: str, arguments: dict[str, Any]) -> dict[str, Any]:
        """
        Returns ``{"status": "done" | "refused", ...}``. What the phone saved is in ``changed``, in its own words.

        :param request_id: the same for everything the person asked for at once. It is undone together.
        """

    async def undo_last(self, request_id: str) -> dict[str, Any]:
        """Undoes the newest request that is not undone. ``changed`` says what that request had changed."""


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

    async def call(self, request_id: str, app: App, tool: str, arguments: dict[str, Any]) -> dict[str, Any]:
        return await self._change(
            CALL_TOOL, requestId=request_id, appId=app.app_id, tool=tool, arguments=arguments
        )

    async def undo_last(self, request_id: str) -> dict[str, Any]:
        return await self._change(UNDO_LAST, requestId=request_id)

    async def _change(self, method: str, **payload: Any) -> dict[str, Any]:
        try:
            return await self._ask(method, **payload)
        except (TimeoutError, rtc.RpcError):
            # The phone may have received it, and may have saved it.
            return {"status": "refused", "code": PHONE_UNREACHABLE, "message": "The phone did not answer."}
