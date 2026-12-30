"""
Runs the thirty requests with a model file on this computer, with the runtime that also runs it on a phone.

    python run_model.py MODEL.litertlm [--think] [--gpu] [--only WORDS]

Needs `litert-lm-api` 0.21.0. The model is never part of this repository.
"""

import argparse
import json
import re
import resource
import sys
import time
from html import unescape
from typing import Any

from cases import CASES, TOOLS, Call
from grade import grade, report

SYSTEM = """\
You help a person use the small apps on their phone, through tools.
- Call one tool when it does what the person asks. Fill in only what the person said. Never make up a value.
- To change or delete something that is saved, call the find tool first.
- If no tool does what they ask, don't call any. Say so in one short sentence.
- If a needed value is missing, don't call a tool. Ask for it in one short question."""

UNREADABLE = "(unreadable call)"


def read_calls(reply: str) -> list[Call]:
    """Reads both ways of writing a call: <function=name><parameter=x> and <function name="name"><param name="x">."""
    calls = []
    for name, body in re.findall(r'<function(?:=|\s+name=)"?([^">\n]+)"?>(.*?)</function>', reply, re.S):
        values = re.findall(r'<param(?:eter)?(?:=|\s+name=)"?([^">\n]+)"?>(.*?)</param(?:eter)?>', body, re.S)
        types = TOOLS.get(name.strip(), {}).get("parameters", {}).get("properties", {})
        calls.append(Call(name.strip(), {k: _value(v, types.get(k, {}).get("type")) for k, v in values}))
    return calls or ([Call(UNREADABLE)] if re.search(r"<function|<tool_call", reply) else [])


def _value(text: str, kind: str | None) -> Any:
    text = unescape(re.sub(r"^<!\[CDATA\[(.*)\]\]>$", r"\1", text.strip(), flags=re.S))
    if kind == "number":
        try:
            number = float(text)
        except ValueError:
            return text
        return int(number) if number.is_integer() else number
    return text


def main() -> None:
    import litert_lm as lm

    options = argparse.ArgumentParser()
    options.add_argument("model")
    options.add_argument("--think", action="store_true")
    options.add_argument("--gpu", action="store_true")
    options.add_argument("--only", default="")
    options = options.parse_args()
    lm.set_min_log_severity(lm.LogSeverity.ERROR)

    results, seconds = [], []
    for case in CASES:
        if options.only not in case.request:
            continue
        tools = [{"type": "function", "function": TOOLS[name]} for name in case.shown]
        # A new engine for each request, because LFM3 may carry state from one conversation into the next.
        backend = lm.Backend.GPU() if options.gpu else lm.Backend.CPU(thread_count=4)
        with (
            lm.Engine(options.model, backend=backend, max_num_tokens=4096) as engine,
            engine.create_conversation(
                system_message=SYSTEM,
                extra_context={"tools": tools},
                automatic_tool_calling=False,
                thinking_config=lm.ThinkingConfig(options.think, 512 if options.think else -1),
                sampler_config=lm.SamplerConfig(top_k=1, temperature=0.0, seed=1),
                max_output_tokens=1024 if options.think else 256,
            ) as talk,
        ):
            started = time.monotonic()
            reply = talk.send_message(case.request)
            seconds.append(time.monotonic() - started)
        text = "".join(part.get("text", "") for part in reply.get("content", []))
        calls = read_calls(text)
        graded = grade(case, calls)
        results.append((case, calls, graded))
        print(
            json.dumps(
                {
                    "right": graded.right,
                    "chosen": graded.chosen,
                    "valid": graded.valid,
                    "kind": case.kind,
                    "request": case.request,
                    "calls": [[c.tool, c.values] for c in calls],
                    "seconds": round(seconds[-1], 1),
                    "reply": text[:400],
                    "thought": len((reply.get("channels") or {}).get("thought", "")),
                },
                ensure_ascii=False,
            ),
            flush=True,
        )
    if not options.only:
        print(report(results), file=sys.stderr)
    middle = sorted(seconds)[len(seconds) // 2]
    # In bytes on a Mac.
    memory = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1e6
    print(f"Middle time {middle:.1f} s, slowest {max(seconds):.1f} s, most memory {memory:.0f} MB", file=sys.stderr)


if __name__ == "__main__":
    main()
