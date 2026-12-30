"""
Writes the search's tools for every step of the tasks, best first. Runs with the search's own Python.

    python task_lists.py SEARCH_FOLDER OUT.jsonl [--named] TASKS.jsonl...

--named takes the wording that names the app. Then only the tools of that app are searched, by the rule of
`Checks.ofNamedApps` in the harness.

The conversation before a step is the one that should have happened, so every run of the assistant gets the same lists.
"""

import json
import re
import sys
from pathlib import Path

NAMED = "--named" in sys.argv
search_folder, out, *files = [part for part in sys.argv[1:] if part != "--named"]
sys.path.insert(0, search_folder)

from best import best  # noqa: E402
from cards import all_cards, test_set  # noqa: E402
from ranking import Asked  # noqa: E402

from tasks import load  # noqa: E402


def of_named_apps(said: str, names: dict[str, str]) -> set[str]:
    """The apps that the sentence names. One ordinary word needs its capital, and the longest name counts."""
    found = {
        app: name
        for app, name in names.items()
        if re.search(rf"(?<!\w){re.escape(name)}(?!\w)", said, re.IGNORECASE if " " in name else 0)
    }
    return {
        app
        for app, name in found.items()
        if not any(name != other and name.lower() in other.lower() for other in found.values())
    }


def main() -> None:
    cards = all_cards()
    search, attackers = best(cards), test_set().attackers()
    everything = {name for name, card in cards.items() if card.app not in attackers}
    names = {id_: app.name for id_, app in test_set().apps().items()}
    with open(out, "w") as file:
        for task in (task for path in files for task in load(Path(path))):
            before: list[dict] = []
            kinds = {item["key"]: item["in"] for item in task["saved"]}
            for number, step in enumerate(task["steps"], 1):
                said = step.get("named", step["said"]) if NAMED else step["said"]
                apps = of_named_apps(said, names)
                hits = search(
                    Asked(said, tuple(before)), {name for name in everything if not apps or cards[name].app in apps}
                )
                file.write(
                    json.dumps({"id": f"{task['id']}/{number}", "tools": [hit.tool for hit in hits[:30]]}) + "\n"
                )
                before.append({"person": said})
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
