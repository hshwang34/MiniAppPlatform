"""Hands the phone a short pass for one conversation, so that no lasting key is ever on the phone."""

import datetime
import hmac
import secrets
from dataclasses import dataclass

from aiohttp import web
from livekit import api

AGENT_NAME = "master"
PASS_LIFETIME = datetime.timedelta(minutes=2)


@dataclass(frozen=True)
class Server:
    #: Where the phone reaches the LiveKit server.
    phone_url: str
    api_key: str
    api_secret: str
    pairing_code: str
    #: Whether the agent can hear. If not, the pass does not let the phone send any sound either.
    hears: bool = True


def make_pass(server: Server) -> dict[str, str | bool]:
    """A pass for a new room that nobody else is in. It is only needed for joining, so it expires quickly."""
    room = f"talk-{secrets.token_hex(16)}"
    token = (
        api.AccessToken(server.api_key, server.api_secret)
        .with_identity("phone")
        .with_ttl(PASS_LIFETIME)
        .with_grants(
            api.VideoGrants(
                room_join=True,
                room=room,
                can_publish=server.hears,
                can_publish_sources=["microphone"] if server.hears else [],
                can_subscribe=True,
                can_publish_data=True,
            )
        )
        .with_room_config(
            api.RoomConfiguration(
                max_participants=2,
                empty_timeout=30,
                departure_timeout=5,
                agents=[api.RoomAgentDispatch(agent_name=AGENT_NAME)],
            )
        )
        .to_jwt()
    )
    return {"url": server.phone_url, "token": token, "hears": server.hears}


def make_app(server: Server) -> web.Application:
    async def conversation(request: web.Request) -> web.Response:
        wanted = f"Bearer {server.pairing_code}".encode()
        if not hmac.compare_digest(request.headers.get("Authorization", "").encode(), wanted):
            return web.json_response({"error": "wrong_code"}, status=401)
        return web.json_response(make_pass(server))

    app = web.Application(client_max_size=1024)
    app.router.add_post("/v1/conversations", conversation)
    return app
