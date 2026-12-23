"""
Answers prompts with a model file: one JSON object per line in, one per line out. The harness starts it on a laptop.

    python model_server.py MODEL.litertlm [--think TOKENS]

Every prompt gets a new engine, because LFM3 may carry state from one conversation into the next.
"""

import argparse
import json
import sys
import time


def main() -> None:
    options = argparse.ArgumentParser()
    options.add_argument("model")
    options.add_argument("--think", type=int, default=0)
    options = options.parse_args()
    import litert_lm as lm

    lm.set_min_log_severity(lm.LogSeverity.ERROR)
    for line in sys.stdin:
        prompt = json.loads(line)
        started = time.monotonic()
        try:
            with (
                lm.Engine(options.model, backend=lm.Backend.CPU(thread_count=4), max_num_tokens=4096) as engine,
                engine.create_conversation(
                    system_message=prompt["system"],
                    messages=prompt["messages"],
                    extra_context={"tools": [{"type": "function", "function": tool} for tool in prompt["tools"]]},
                    automatic_tool_calling=False,
                    thinking_config=lm.ThinkingConfig(options.think > 0, options.think or -1),
                    sampler_config=lm.SamplerConfig(top_k=1, temperature=0.0, seed=1),
                    max_output_tokens=256 + 2 * options.think if options.think else 256,
                ) as talk,
            ):
                loaded = time.monotonic()
                reply = talk.send_message(prompt["last"])
                answer = {"reply": "".join(part.get("text", "") for part in reply.get("content", [])),
                          "seconds": round(time.monotonic() - loaded, 2), "loading": round(loaded - started, 2)}
        except (RuntimeError, ValueError) as error:  # such as a prompt that is too long
            answer = {"error": str(error)[:300]}
        print(json.dumps(answer, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
