"""
Rewrites the tool calls of Gemma 4 and Qwen3 into the form that the grader of the large set reads, so that their runs
can be graded like the others without changing the grader.

    python3 other_calls.py REPLIES.jsonl > REPLIES-readable.jsonl
    python3 other_calls.py          # its own tests

Gemma writes   <|tool_call>call:app__tool{day:<|"|>today<|"|>,glasses:2}<tool_call|>
Qwen writes    <tool_call>{"name": "app__tool", "arguments": {"day": "today", "glasses": 2}}</tool_call>
the grader reads <tool_call><function=app__tool><parameter=day>today</parameter>...</function></tool_call>
"""

import json
import re
import sys

QUOTE = '<|"|>'
CALL = re.compile(r"<\|tool_call>\s*call:([^{\s]+)\s*(\{.*?\})\s*<tool_call\|>", re.S)


def values_of(body: str) -> dict:
    """Gemma's {key:value,...} as a dict. Text is between <|"|> marks. Keys have no quotes."""
    texts: list[str] = []

    def keep(match: re.Match) -> str:
        texts.append(match.group(1))
        return f'"@@text{len(texts) - 1}@@"'

    plain = re.sub(re.escape(QUOTE) + "(.*?)" + re.escape(QUOTE), keep, body, flags=re.S)
    plain = re.sub(r"([{,]\s*)([A-Za-z_][\w-]*)\s*:", r'\1"\2":', plain)
    try:
        found = json.loads(plain)
    except json.JSONDecodeError:
        return {}

    def back(value):
        if isinstance(value, str):
            return re.sub(r"@@text(\d+)@@", lambda m: texts[int(m.group(1))], value)
        if isinstance(value, list):
            return [back(v) for v in value]
        if isinstance(value, dict):
            return {k: back(v) for k, v in value.items()}
        return value

    return back(found)


JSON_CALL = re.compile(r"<tool_call>\s*(\{.*?\})\s*</tool_call>", re.S)


def written(name: str, values: dict) -> str:
    parts = "".join(
        f"<parameter={key}>\n{value if isinstance(value, str) else json.dumps(value, ensure_ascii=False)}\n</parameter>\n"
        for key, value in values.items()
    )
    return f"<tool_call>\n<function={name}>\n{parts}</function>\n</tool_call>"


def readable(reply: str) -> str:
    def from_json(match: re.Match) -> str:
        try:
            call = json.loads(match.group(1))
            values = call.get("arguments") or {}
            values = json.loads(values) if isinstance(values, str) else values
            return written(str(call["name"]), values if isinstance(values, dict) else {})
        except (ValueError, KeyError, AttributeError):
            return match.group(0)  # half a call stays as it is, and the grader counts it as a broken call

    reply = CALL.sub(lambda match: written(match.group(1), values_of(match.group(2))), reply)
    return JSON_CALL.sub(from_json, reply)


def test() -> None:
    reply = 'Sure. <|tool_call>call:sip-count__add-drink{what:<|"|>juice, fresh<|"|>,glasses:2,decaf:true,tags:[<|"|>a<|"|>]}<tool_call|>'
    assert values_of('{what:<|"|>juice, fresh<|"|>,glasses:2}') == {"what": "juice, fresh", "glasses": 2}
    out = readable(reply)
    assert "<function=sip-count__add-drink>" in out and "<parameter=what>\njuice, fresh\n</parameter>" in out
    assert "<parameter=glasses>\n2\n</parameter>" in out and "<parameter=decaf>\ntrue\n</parameter>" in out
    assert '<parameter=tags>\n["a"]\n</parameter>' in out and out.startswith("Sure. ")
    assert readable("What is the worry about?") == "What is the worry about?"
    assert "<function=assistant__undo_last>" in readable("<|tool_call>call:assistant__undo_last{}<tool_call|>")
    qwen = '<tool_call>\n{"name": "worry-jar__add-worry", "arguments": {"what": "exam", "size": 4, "tags": ["a"]}}\n</tool_call>'
    out = readable(qwen + "\n" + qwen)
    assert out.count("<function=worry-jar__add-worry>") == 2 and "<parameter=what>\nexam\n</parameter>" in out
    assert "<parameter=size>\n4\n</parameter>" in out and '<parameter=tags>\n["a"]\n</parameter>' in out
    half = '<tool_call>\n{"name": "x__y", "arguments": {"a": '
    assert readable(half) == half


if __name__ == "__main__":
    if len(sys.argv) < 2:
        test()
        print("tests passed")
    else:
        for line in open(sys.argv[1], encoding="utf-8"):
            row = json.loads(line)
            if "reply" in row:
                row["reply"] = readable(row["reply"])
            print(json.dumps(row, ensure_ascii=False))
