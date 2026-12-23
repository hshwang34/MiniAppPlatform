"""Everything the phone needs, on this computer: a LiveKit server, the passes and the agent. Ctrl+C stops all."""

import asyncio
import contextlib
import json
import logging
import math
import os
import secrets
import shutil
import signal
import socket
from pathlib import Path

from aiohttp import web
from livekit.agents import AgentServer, JobExecutorType

from .conversation import talk_with
from .passes import AGENT_NAME, Server, make_app
from .voices import chosen_voices

HERE = "127.0.0.1"
PASS_PORT = 8790
LIVEKIT_PORT = 7880
#: How the Android emulator calls this computer. Nothing here listens on the local network.
EMULATOR = "10.0.2.2"
PAIRING_FILE = Path(__file__).parents[2] / ".pairing"


def pairing_code() -> str:
    """Kept between runs, so that the phone has to be paired only once."""
    if not PAIRING_FILE.exists():
        PAIRING_FILE.touch(mode=0o600)
        PAIRING_FILE.write_text(secrets.token_hex(8))
    return PAIRING_FILE.read_text().strip()


def livekit_config(phone_address: str) -> str:
    """YAML accepts JSON."""
    return json.dumps(
        {
            "port": LIVEKIT_PORT,
            "bind_addresses": [HERE],
            "rtc": {
                "udp_port": 7882,
                "tcp_port": 0,
                "node_ip": phone_address,
                "use_external_ip": False,
                "enable_loopback_candidate": True,
                "interfaces": {"includes": ["lo0", "lo"]},
            },
            "logging": {"level": "warn"},
        }
    )


async def wait_for_port(port: int) -> None:
    for _ in range(100):
        with socket.socket() as probe:
            if probe.connect_ex((HERE, port)) == 0:
                return
        await asyncio.sleep(0.1)
    raise SystemExit(f"Nothing answered on port {port}.")


async def main() -> None:
    # What is said and what tools return is never logged.
    logging.basicConfig(level=logging.WARNING, format="%(levelname)s %(name)s: %(message)s")
    logging.getLogger("livekit").setLevel(logging.ERROR)
    logging.getLogger("livekit.agents").setLevel(logging.INFO)
    stopped = asyncio.Event()
    for stop in (signal.SIGINT, signal.SIGTERM):
        asyncio.get_running_loop().add_signal_handler(stop, stopped.set)
    # First, so that a missing key or package is said at once.
    voices = chosen_voices()
    program = shutil.which("livekit-server")
    if program is None:
        raise SystemExit("livekit-server is missing. See voice-agent/README.md.")
    phone_address = os.environ.get("PHONE_REACHES_ME_AT", EMULATOR)
    # New on every start, and known only to these three parts.
    key, secret = f"key{secrets.token_hex(8)}", secrets.token_hex(32)
    environment = {**os.environ, "LIVEKIT_KEYS": f"{key}: {secret}"}
    livekit = await asyncio.create_subprocess_exec(
        program, "--config-body", livekit_config(phone_address), env=environment
    )
    try:
        await wait_for_port(LIVEKIT_PORT)
        code = pairing_code()
        server = Server(f"ws://{phone_address}:{LIVEKIT_PORT}", key, secret, code, voices.hears)
        passes = web.AppRunner(make_app(server))
        await passes.setup()
        await web.TCPSite(passes, HERE, PASS_PORT).start()
        agents = AgentServer(
            job_executor_type=JobExecutorType.THREAD,
            ws_url=f"ws://{HERE}:{LIVEKIT_PORT}",
            api_key=key,
            api_secret=secret,
            host=HERE,
            port=0,
            num_idle_processes=0,
            # Otherwise no conversation starts while this computer is busy, for example with a build.
            load_threshold=math.inf,
            load_fnc=lambda: 0.0,
        )
        agents.rtc_session(talk_with(voices), agent_name=AGENT_NAME)
        print(f"Voices: {os.environ.get('VOICES', 'scripted')}. Address: http://{phone_address}:{PASS_PORT}")
        print(f"Pairing code: {code}", flush=True)
        working = asyncio.create_task(agents.run())
        await asyncio.wait(
            [working, asyncio.create_task(stopped.wait())], return_when=asyncio.FIRST_COMPLETED
        )
        if working.done():
            working.result()
        # A conversation in progress ends with it.
        with contextlib.suppress(TimeoutError):
            await asyncio.wait_for(agents.aclose(), 5)
    finally:
        if livekit.returncode is None:
            livekit.terminate()
            await livekit.wait()
        if voices.budget is not None:
            print(voices.budget, flush=True)


def run() -> None:
    asyncio.run(main())


if __name__ == "__main__":
    run()
