"""Joins a room, connects the master agent to the phone in it, and leaves with the phone."""

import json
from collections.abc import Awaitable, Callable

from livekit import rtc
from livekit.agents import AgentSession, JobContext
from livekit.agents.voice.room_io import RoomOptions, TextInputEvent, TextInputOptions

from .master import MasterAgent, make_session
from .phone import DECISION, RoomPhone
from .voices import Voices

#: Set on the agent in the room, so that the phone can show that a request failed.
FAILED = "miniapps.failed"


def talk_with(voices: Voices) -> Callable[[JobContext], Awaitable[None]]:
    async def talk_in_room(ctx: JobContext) -> None:
        await talk(ctx, voices)

    return talk_in_room


async def talk(ctx: JobContext, voices: Voices) -> None:
    await ctx.connect()
    person = await ctx.wait_for_participant()

    async def failed(yes: bool) -> None:
        await ctx.room.local_participant.set_attributes({FAILED: "yes" if yes else ""})

    agent = MasterAgent(RoomPhone(ctx.room, person.identity), failed, voices.budget)
    session = make_session(voices)

    async def decided(data: rtc.RpcInvocationData) -> str:
        if data.caller_identity != person.identity:
            raise rtc.RpcError(403, "Only the phone can report a decision.")
        decision = json.loads(data.payload)
        await agent.decided(decision["callId"], decision["outcome"])
        return ""

    async def typed(_session: AgentSession, event: TextInputEvent) -> None:
        await agent.typed(event.text)

    ctx.room.local_participant.register_rpc_method(DECISION, decided)
    await session.start(
        agent,
        room=ctx.room,
        room_options=RoomOptions(
            participant_identity=person.identity,
            audio_input=voices.hears,
            audio_output=voices.hears,
            text_input=TextInputOptions(text_input_cb=typed),
            delete_room_on_close=True,
        ),
        # Nothing said is stored or sent anywhere by LiveKit's own recording.
        record=False,
    )
