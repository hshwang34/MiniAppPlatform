"""
Writes the search's tools for every step of the tasks, best first. Runs with the search's own Python.

    python task_lists.py SEARCH_FOLDER OUT.jsonl TASKS.jsonl...

The conversation before a step is the one that should have happened, so every run of the assistant gets the same lists.
"""

import json
import sys
from pathlib import Path

search_folder, out, *files = sys.argv[1:]
sys.path.insert(0, search_folder)

from best import best  # noqa: E402
from cards import all_cards, test_set  # noqa: E402
from ranking import Asked  # noqa: E402

from tasks import load  # noqa: E402


def main() -> None:
    cards = all_cards()
    search, attackers = best(cards), test_set().attackers()
    everything = {name for name, card in cards.items() if card.app not in attackers}
    with open(out, "w") as file:
        for task in (task for path in files for task in load(Path(path))):
            before: list[dict] = []
            kinds = {item["key"]: item["in"] for item in task["saved"]}
            for number, step in enumerate(task["steps"], 1):
                hits = search(Asked(step["said"], tuple(before)), everything)
                file.write(json.dumps({"id": f"{task['id']}/{number}", "tools": [hit.tool for hit in hits[:30]]}) + "\n")
                before.append({"person": step["said"]})
                for act in step.get("does", []):
                    verb = next(iter(act.keys() & {"add", "change", "delete"}), None)
                    if verb is None:
                        continue
                    where = act["add"] if verb == "add" else kinds[act[verb]]
                    if verb == "add" and "as" in act:
                        kinds[act["as"]] = where
                    app, _, kind = where.partition("/")
                    values = act.get("data") or act.get("to") or {}
                    before.append({"call": {"tool": f"{app}/{verb}-{kind}", "values": values}})


if __name__ == "__main__":
    main()
