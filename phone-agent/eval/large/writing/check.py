"""Checks the files in `v1/` and `../described/` against the app definitions and the shape that `brief-v1.md` asks for."""

import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import dataset  # noqa: E402

ORDER = ["direct", "casual", "question", "indirect", "short", "direct", "casual", "indirect"]


def problems(app: dataset.App, written: dict) -> list[str]:
    out = []

    def asks(where: str, items: object) -> None:
        if not isinstance(items, list) or [a.get("form") for a in items if isinstance(a, dict)] != ORDER:
            out.append(f"{where}: needs eight example requests with the forms in the brief's order")
        elif any(not str(a.get("text", "")).strip() for a in items):
            out.append(f"{where}: an empty example request")

    for key in ("plain", "when"):
        if not written.get("about", {}).get(key):
            out.append(f"about.{key} is missing")
    for tool in app.tools:
        if tool.type:
            kind = written.get("types", {}).get(tool.type)
            if not kind or not kind.get("holds") or not kind.get("alsoCalled"):
                out.append(f"type {tool.type}: holds or alsoCalled is missing")
            else:
                asks(tool.name, kind.get("asks", {}).get(tool.name.partition("-")[0]))
        else:
            own = written.get("tools", {}).get(tool.name)
            if not own or not own.get("plain") or not own.get("full"):
                out.append(f"tool {tool.name}: plain or full is missing")
            else:
                asks(tool.name, own.get("asks"))
    return sorted(set(out))


def problems_v2(app: dataset.App, written: dict) -> list[str]:
    out = []
    for tool in app.tools:
        entry = (
            written.get("types", {}).get(tool.type, {}).get(tool.name.partition("-")[0])
            if tool.type
            else written.get("tools", {}).get(tool.name)
        )
        if not entry or not all(entry.get(f) for f in ("does", "when", "not_for", "tags")):
            out.append(f"{tool.name}: does, when, not_for or tags is missing")
        elif not entry["when"].startswith("For when") or not entry["not_for"].startswith("Not for"):
            out.append(f"{tool.name}: when must start 'For when' and not_for 'Not for'")
    return out


def main() -> None:
    bad = 0
    for path in sorted((HERE.parent / "described").glob("*.json")):
        found = problems_v2(dataset.apps()[path.stem], json.loads(path.read_text()))
        bad += len(found)
        for line in found:
            print(f"described/{path.stem}: {line}")
    for path in sorted((HERE / "v1").glob("*.json")):
        found = problems(dataset.apps()[path.stem], json.loads(path.read_text()))
        bad += len(found)
        for line in found:
            print(f"{path.stem}: {line}")
    print(f"{len(list((HERE / 'v1').glob('*.json')))} files, {bad} problems")
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
