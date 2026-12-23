"""Joins a room, connects the master agent to the phone in it, and leaves with the phone."""

import json

from livekit import rtc
from livekit.agents import AgentSession, JobContext
from livekit.agents.voice.room_io import RoomOptions, TextInputEvent, TextInputOptions

from .master import MasterAgent, make_session
from .phone import DECISION, RoomPhone
from .voices import chosen_voices


async def talk(ctx: JobContext) -> None:
    await ctx.connect()
    person = await ctx.wait_for_participant()
    agent = MasterAgent(RoomPhone(ctx.room, person.identity))
    session = make_session(chosen_voices())

    async def decided(data: rtc.RpcInvocationData) -> str:
        if data.caller_identity != person.identity:
            raise rtc.RpcError(403, "Only the phone can report a decision.")
        decision = json.loads(data.payload)
        await agent.decided(decision["callId"], decision["outcome"], decision.get("message"))
        return ""

    async def typed(_session: AgentSession, event: TextInputEvent) -> None:
        await agent.typed(event.text)

    ctx.room.local_participant.register_rpc_method(DECISION, decided)
    await session.start(
        agent,
        room=ctx.room,
        room_options=RoomOptions(
            participant_identity=person.identity,
            text_input=TextInputOptions(text_input_cb=typed),
            delete_room_on_close=True,
        ),
        # Nothing said is stored or sent anywhere by LiveKit's own recording.
        record=False,
    )
