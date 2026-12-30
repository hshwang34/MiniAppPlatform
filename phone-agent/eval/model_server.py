"""
Answers prompts with a model file: one JSON object per line in, one per line out. The harness starts it on a laptop.

    python model_server.py MODEL.litertlm [--think TOKENS] [--answer TOKENS] [--cache FILE]

Every prompt gets a new engine, because LFM3 may carry state from one conversation into the next.
--think is the most tokens of thinking for prompts that ask for it. --cache keeps the answers, because the same prompt
always gets the same one. So a run with one change only waits for the prompts that the change touches.
"""

import argparse
import hashlib
import json
import sys
import time
from pathlib import Path


def main() -> None:
    options = argparse.ArgumentParser()
    options.add_argument("model")
    options.add_argument("--think", type=int, default=0)
    options.add_argument("--cache")
    options.add_argument("--answer", type=int, default=256, help="the most tokens without thinking")
    options = options.parse_args()
    import litert_lm as lm

    lm.set_min_log_severity(lm.LogSeverity.ERROR)
    cache = Path(options.cache) if options.cache else None
    known = (
        {row.pop("key"): row for row in map(json.loads, cache.read_text().splitlines())}
        if cache and cache.exists()
        else {}
    )
    for line in sys.stdin:
        prompt = json.loads(line)
        think = options.think if prompt["think"] else 0
        key = hashlib.sha256(
            json.dumps(
                [Path(options.model).name, think, prompt, *([options.answer] if options.answer != 256 else [])]
            ).encode()
        ).hexdigest()
        if key in known:
            print(json.dumps(known[key], ensure_ascii=False), flush=True)
            continue
        started = time.monotonic()
        try:
            with (
                lm.Engine(options.model, backend=lm.Backend.CPU(thread_count=4), max_num_tokens=4096) as engine,
                engine.create_conversation(
                    system_message=prompt["system"],
                    messages=prompt["messages"],
                    extra_context={"tools": [{"type": "function", "function": tool} for tool in prompt["tools"]]},
                    automatic_tool_calling=False,
                    thinking_config=lm.ThinkingConfig(think > 0, think or -1),
                    sampler_config=lm.SamplerConfig(top_k=1, temperature=0.0, seed=1),
                    max_output_tokens=options.answer + 2 * think,
                ) as talk,
            ):
                loaded = time.monotonic()
                reply = talk.send_message(prompt["last"])
                answer = {
                    "reply": "".join(part.get("text", "") for part in reply.get("content", [])),
                    "seconds": round(time.monotonic() - loaded, 2),
                    "loading": round(loaded - started, 2),
                }
            if cache:
                with cache.open("a") as file:
                    file.write(json.dumps({"key": key} | answer, ensure_ascii=False) + "\n")
        except (RuntimeError, ValueError) as error:  # such as a prompt that is too long
            answer = {"error": str(error)[:300]}
        print(json.dumps(answer, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
