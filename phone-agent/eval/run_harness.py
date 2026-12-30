"""
Runs requests of the large set through the harness with a real model, and saves what it did.

    python run_harness.py MODEL.litertlm --data FOLDER --same-as REPLIES.jsonl --out RUN.jsonl [--think TOKENS] [--cache FILE]

The requests and the lists of tools are those of an earlier run without the harness, so the two can be compared. A run
that was stopped goes on where it was. Each row also has every raw answer of the model ("answers"). The first one shows
what the model does with the dates worked out, but before any check.
"""

import argparse
import json
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent


def main() -> None:
    options = argparse.ArgumentParser()
    options.add_argument("model")
    options.add_argument("--data", required=True)
    options.add_argument("--same-as", required=True)
    options.add_argument("--out", required=True)
    options.add_argument("--think", type=int, default=0)
    options.add_argument("--cache")
    options = options.parse_args()
    sys.path.insert(0, options.data)
    import dataset
    import days
    from harness_cases import case

    requests = {request.id: request for request in dataset.requests("dev")}
    out = Path(options.out)
    done = {json.loads(line)["id"] for line in out.read_text().splitlines()} if out.exists() else set()
    rows = [
        row
        for row in map(json.loads, Path(options.same_as).read_text().splitlines())
        if requests[row["id"]].said == row["said"] and row["id"] not in done
    ]
    lines = "".join(
        json.dumps(case(requests[row["id"]], row["shown"]) | {"today": days.SAYS}, ensure_ascii=False) + "\n"
        for row in rows
    )
    server = [
        sys.executable,
        str(HERE / "model_server.py"),
        str(Path(options.model).resolve()),
        "--think",
        str(options.think),
        *(["--cache", str(Path(options.cache).resolve())] if options.cache else []),
    ]
    command = [
        "./gradlew",
        "-q",
        "--console=plain",
        ":phone-agent:harness:runRequests",
        f"-Ptoday={days.TODAY}",
        "-Pserver=" + "\n".join(server),
        f"-Pthink={str(options.think > 0).lower()}",
    ]
    # A file and not a pipe: with a pipe, both sides can wait for each other forever.
    with tempfile.TemporaryFile("w+", encoding="utf-8") as given:
        given.write(lines)
        given.flush()
        given.seek(0)
        running = subprocess.Popen(command, cwd=HERE.parents[1], stdin=given, stdout=subprocess.PIPE, text=True)
    for row, line in zip(rows, running.stdout, strict=False):
        result = json.loads(line)
        assert result["id"] == row["id"]
        with out.open("a") as file:
            file.write(json.dumps(result | {"shown": row["shown"]}, ensure_ascii=False) + "\n")
    if running.wait():
        sys.exit("The run failed.")
    print(f"{len(rows)} requests")


if __name__ == "__main__":
    main()
