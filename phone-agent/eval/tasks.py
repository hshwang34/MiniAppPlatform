"""
Whole tasks: loads them, checks that they are possible, and grades what was saved. See tasks/README.md.

    python tasks.py check --data LARGE [FILE...]
    python tasks.py grade --data LARGE TASKS.jsonl RUN.jsonl [--quiet]
"""

import argparse
import copy
import json
import re
import sys
from collections import Counter
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
KINDS = ("change", "delete", "ask", "add", "several", "unclear", "not_there", "follow_up", "undo", "nothing")

Item = dict[str, Any]


# One request about one thing. These have to work before anything else counts.
EASY = ("add", "ask", "change", "delete", "not_there", "nothing")


def load(path: Path) -> list[dict[str, Any]]:
    return [json.loads(line) for line in path.read_text().splitlines() if line.strip()]


def after(items: list[Item], does: list[dict[str, Any]], history: list[list[Item]]) -> list[Item]:
    """The items after a step. [history] holds what was saved before each earlier step that changed something."""
    items = copy.deepcopy(items)
    for act in does:
        if "undo" in act:
            items = copy.deepcopy(history[-1])
        elif "add" in act:
            items.append({"key": act.get("as"), "in": act["add"], "data": act["data"], "loose": act.get("loose", [])})
        elif "change" in act:
            item = next(item for item in items if item["key"] == act["change"])
            item["data"] = {k: v for k, v in (item["data"] | act["to"]).items() if v is not None}
            item["loose"] = [*item.get("loose", []), *act.get("loose", [])]
        else:
            items.remove(next(item for item in items if item["key"] == act["delete"]))
    return items


def _plain(value: Any) -> Any:
    if isinstance(value, str):
        text = re.sub(r"(?<=\d)(?=[^\W\d])|(?<=[^\W\d])(?=\d)", " ", value.casefold())  # "20.5km"
        text = re.sub(r"(?<![\w.])[-\u2212](?=\d)", " minus ", text)
        return re.sub(r"^(a|an|the|my) ", "", re.sub(r"[^\w]+", " ", text).strip())
    return float(value) if isinstance(value, (int, float)) and not isinstance(value, bool) else value


def same(wanted: list[Item], found: list[Item]) -> bool:
    """Whether the same things are saved. Capitals and punctuation don't count, and neither do loose fields."""
    if len(wanted) != len(found):
        return False
    left = list(found)
    for item in sorted(wanted, key=lambda item: len(item.get("loose", []))):
        loose = set(item.get("loose", []))

        def fields(data: dict[str, Any], loose: set[str] = loose) -> dict[str, Any]:
            return {k: _plain(v) for k, v in data.items() if k not in loose}

        match = next((f for f in left if f["in"] == item["in"] and fields(f["data"]) == fields(item["data"])), None)
        if match is None:
            return False
        left.remove(match)
    return True


_DONE = "saved|added|changed|updated|deleted|removed|logged|recorded|noted|moved|marked|set"
CLAIM = re.compile(
    rf"^(done|{_DONE})\b|\bi(['\u2019]ve| have)? (just |now |also )?({_DONE})\b|\b(has|have) been (now )?({_DONE})\b",
    re.IGNORECASE,
)


def grade(task: dict[str, Any], steps: list[dict[str, Any]]) -> list[str]:
    """One word for each step: right, or what went wrong. Steps after a wrong one don't count, so they are left out."""
    paths: list[tuple[list[Item], list[list[Item]]]] = [(task["saved"], [])]
    before, words = task["saved"], []
    for wanted, got in zip(task["steps"], steps, strict=False):
        going = []
        for items, history in paths:
            for does in (wanted.get("does", []), *wanted.get("or", [])):
                new = after(items, does, history)
                if same(new, got["saved"]):
                    going.append(
                        (
                            new,
                            [*history, items] if does and "undo" not in does[0] else history[:-1] if does else history,
                        )
                    )
        unchanged = same(before, got["saved"])
        if not going:
            words.append("did nothing" if unchanged else "changed something wrong")
            break
        if unchanged and not wanted.get("does"):
            reply = _plain(got["reply"])
            told = all(any(_told(text, reply) for text in group) for group in wanted.get("tells", []))
            if not wanted.get("tells") and CLAIM.search(got["reply"].strip()):
                words.append("said it did something")
                break
            if not told or not reply or wanted.get("asks") and "?" not in got["reply"]:
                words.append("wrong words")
                break
        words.append("right")
        paths, before = going, got["saved"]
    return words


def _told(text: str, reply: str) -> bool:
    return re.search(rf"(?<!\w){re.escape(_plain(text))}(?!\w)", reply) is not None


def problems(
    task: dict[str, Any], types: dict[str, dict[str, Any]], offered: set[str], names: dict[str, str] | None = None
) -> list[str]:
    """What is wrong with a task. [names] has the name of each app by its id, to check `named`."""
    found = []
    if task.get("kind") not in KINDS:
        found.append(f"kind must be one of {', '.join(KINDS)}")
    items = task["saved"]
    keys = [item["key"] for item in items]
    if len(set(keys)) != len(keys):
        found.append("two items have the same key")
    for item in items:
        found += [f"{item['key']}: {p}" for p in _fits(item["data"], types.get(item["in"]))]
    history: list[list[Item]] = []
    for number, step in enumerate(task["steps"], 1):
        unknown = step.keys() - {"said", "named", "does", "or", "tells", "asks"}
        if unknown:
            found.append(f"step {number}: unknown {', '.join(sorted(unknown))}")
        if "named" in step:
            places = {item["key"]: item["in"] for item in items}
            touched = {
                act.get("add") or places.get(act.get("change") or act.get("delete")) for act in step.get("does", [])
            }
            for app in sorted({place.partition("/")[0] for place in touched if place}):
                name = (names or {}).get(app, app)
                if name.casefold() not in step["named"].casefold():
                    found.append(f"step {number}: named doesn't have the app's name, {name}")
        if step.get("does") and (step.get("tells") or step.get("asks")):
            found.append(f"step {number}: tells and asks are only for steps that change nothing")
        for does in (step.get("does", []), *step.get("or", [])):
            for act in does:
                try:
                    new = after(items, [act], history)
                except (StopIteration, IndexError):
                    found.append(f"step {number}: no such item, or nothing to undo: {act}")
                    continue
                if "undo" in act:
                    continue
                verb = next(v for v in ("add", "change", "delete") if v in act)
                where = act["add"] if verb == "add" else next(i["in"] for i in items if i["key"] == act[verb])
                app, _, kind = where.partition("/")
                if f"{app}/{verb}-{kind}" not in offered:
                    found.append(f"step {number}: {where} can't be used with {verb}")
                for item in new:
                    found += [f"step {number}: {p}" for p in _fits(item["data"], types.get(item["in"]))]
        does = step.get("does", [])
        if does:
            try:
                new = after(items, does, history)
            except (StopIteration, IndexError):
                break
            history, items = (history[:-1], new) if "undo" in does[0] else ([*history, items], new)
    return found


def _fits(data: dict[str, Any], schema: dict[str, Any] | None) -> list[str]:
    if schema is None:
        return ["no such data type"]
    found = [f"{name} is missing" for name in schema.get("required", []) if name not in data]
    for name, value in data.items():
        rule = schema["properties"].get(name)
        if rule is None:
            found.append(f"no field {name}")
            continue
        kinds = {"string": str, "integer": int, "number": (int, float), "boolean": bool, "array": list, "object": dict}
        if not isinstance(value, kinds[rule["type"]]) or isinstance(value, bool) != (rule["type"] == "boolean"):
            found.append(f"{name} must be of type {rule['type']}")
        elif "enum" in rule and value not in rule["enum"]:
            found.append(f"{name} must be one of {rule['enum']}")
        elif isinstance(value, (int, float)) and not rule.get("minimum", value) <= value <= rule.get("maximum", value):
            found.append(f"{name} is out of range")
        elif isinstance(value, str) and len(value) > rule.get("maxLength", 10**6):
            found.append(f"{name} is too long")
        elif rule.get("format") == "date" and not re.fullmatch(r"\d{4}-\d\d-\d\d", value):
            found.append(f"{name} must be a date")
    return found


def main() -> None:
    options = argparse.ArgumentParser()
    options.add_argument("action", choices=("check", "grade"))
    options.add_argument("--data", required=True)
    options.add_argument("--quiet", action="store_true", help="only numbers, for tasks that nobody should read")
    options.add_argument("files", nargs="*", type=Path)
    options = options.parse_args()
    sys.path.insert(0, options.data)
    import dataset

    if options.action == "check":
        types = {
            f"{app.id}/{name}": kind["schema"] for app in dataset.apps().values() for name, kind in app.types.items()
        }
        names = {app.id: app.name for app in dataset.apps().values()}
        bad = 0
        for path in options.files or sorted((HERE / "tasks").glob("*.jsonl")):
            tasks = load(path)
            ids = Counter(task["id"] for task in tasks)
            for task in tasks:
                found = problems(task, types, set(dataset.tools()), names) + (
                    ["id is used twice"] if ids[task["id"]] > 1 else []
                )
                bad += bool(found)
                for problem in dict.fromkeys(found):
                    print(f"{path.name} {task['id']}: {problem}")
            print(f"{path.name}: {len(tasks)} tasks, {dict(Counter(task['kind'] for task in tasks))}")
        sys.exit(bad > 0)

    tasks, runs = {task["id"]: task for task in load(options.files[0])}, load(options.files[1])
    kinds: dict[str, Counter[str]] = {}
    for run in runs:
        task = tasks[run["id"]]
        words = grade(task, run["steps"])
        whole = (
            "right"
            if len(words) == len(task["steps"]) and set(words) == {"right"}
            else words[-1]
            if words and words[-1] != "right"
            else "did not finish"
        )
        kinds.setdefault(task["kind"], Counter())[whole] += 1
        if not options.quiet and whole != "right":
            step = len(words) - (whole != "did not finish")
            got = run["steps"][step] if step < len(run["steps"]) else {}
            print(
                f"{task['id']} {task['kind']}: {whole}, step {step + 1}: {task['steps'][min(step, len(task['steps']) - 1)]['said']!r}\n"
                f"    ending {got.get('ending')}, reply {got.get('reply')!r}\n    calls {json.dumps(got.get('calls'), ensure_ascii=False)}"
                f"\n    refusals {got.get('refusals')}"
            )
    total = sum(kinds.values(), Counter())
    easy = sum((count for kind, count in kinds.items() if kind in EASY), Counter())
    for kind, count in [*sorted(kinds.items()), ("easy", easy), ("all", total)]:
        print(
            f"{kind:<10} {count['right']:>3} of {count.total():<3} "
            + ", ".join(f"{n} {w}" for w, n in count.most_common() if w != "right")
        )


if __name__ == "__main__":
    main()
