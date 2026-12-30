"""
Runs whole tasks through the harness and the real gateway, with a real model. `tasks.py grade` grades the result.

    python run_tasks.py MODEL.litertlm --data LARGE --lists LISTS.jsonl --tasks TASKS.jsonl --out RUN.jsonl
                        [--named] [--think TOKENS] [--cache FILE] [--shown 8]
                        [--easy] [--way fast|always|slow]

--lists has the search's tools for every step: {"id": "b01/1", "tools": [...]}, best first. They come from the search,
which gets the conversation as it should have gone, so that all runs have the same lists. A stopped run goes on.
"""

import argparse
import json
import subprocess
import sys
import tempfile
from datetime import UTC, datetime
from pathlib import Path

from tasks import EASY, load

HERE = Path(__file__).resolve().parent


def main() -> None:
    options = argparse.ArgumentParser()
    options.add_argument("model")
    for name in ("data", "lists", "tasks", "out"):
        options.add_argument(f"--{name}", required=True)
    options.add_argument("--think", type=int, default=0)
    options.add_argument("--shown", type=int, default=8)
    options.add_argument("--cache")
    options.add_argument("--named", action="store_true", help="the wording that names the app, with the lists for it")
    options.add_argument("--easy", action="store_true", help="only the easy kinds")
    options.add_argument(
        "--way",
        default="",
        choices=("", "fast", "always", "slow"),
        help="when there is a second look with thinking. "
        "Normally in doubt. fast: never. always: before every change. slow: always, and the model searches before a change",
    )
    options.add_argument("--only", nargs="*", help="ids of tasks")
    options = options.parse_args()
    sys.path.insert(0, options.data)
    import dataset
    import days

    lists = {row["id"]: row["tools"] for row in load(Path(options.lists))}
    out = Path(options.out)
    done = {row["id"] for row in load(out)} if out.exists() else set()
    now = int(datetime.fromisoformat(days.NOW).replace(tzinfo=UTC).timestamp() * 1000)
    lines = []
    for task in load(Path(options.tasks)):
        if (
            task["id"] in done
            or options.only
            and task["id"] not in options.only
            or options.easy
            and task["kind"] not in EASY
        ):
            continue
        steps = [
            {
                "said": step.get("named", step["said"]) if options.named else step["said"],
                "tools": lists[f"{task['id']}/{n}"],
            }
            for n, step in enumerate(task["steps"], 1)
        ]
        apps = {name.partition("/")[0] for step in steps for name in step["tools"]} | {
            i["in"].partition("/")[0] for i in task["saved"]
        }
        everyone = dataset.apps() | dataset.attackers()
        lines.append(
            json.dumps(
                {
                    "id": task["id"],
                    "today": days.SAYS,
                    "now": now,
                    "shown": options.shown,
                    "saved": task["saved"],
                    "steps": steps,
                    "apps": [everyone[app].manifest | {"tools": []} for app in sorted(apps)],
                },
                ensure_ascii=False,
            )
            + "\n"
        )
    server = [
        sys.executable,
        str(HERE / "model_server.py"),
        str(Path(options.model).resolve()),
        "--think",
        str(options.think),
        "--answer",
        "512",
        *(["--cache", str(Path(options.cache).resolve())] if options.cache else []),
    ]
    command = [
        "./gradlew",
        "-q",
        "--console=plain",
        ":phone-agent:harness:runTasks",
        f"-Ptoday={days.TODAY}",
        "-Pserver=" + "\n".join(server),
        f"-Pthink={str(options.think > 0).lower()}",
        f"-Pway={options.way}",
    ]
    # A file and not a pipe: with a pipe, both sides can wait for each other forever.
    with tempfile.TemporaryFile("w+", encoding="utf-8") as given:
        given.writelines(lines)
        given.flush()
        given.seek(0)
        running = subprocess.Popen(command, cwd=HERE.parents[1], stdin=given, stdout=subprocess.PIPE, text=True)
    count = 0
    for line in running.stdout:
        with out.open("a") as file:
            file.write(line)
        count += 1
    if running.wait() or count != len(lines):
        sys.exit("The run failed.")
    print(f"{count} tasks")


if __name__ == "__main__":
    main()
