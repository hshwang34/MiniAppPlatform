"""
Writes the average vector of the general requests, which the search on the phone takes away from every request.
Run it again when the model or `general-requests.txt` changes:

    .venv/bin/python make_average.py
"""

from pathlib import Path

from best import general_average
from models import Lfm25

OUT = (
    Path(__file__).resolve().parent.parent
    / "harness/src/main/resources/dev/miniapp/harness/search/request-average-lfm25.f32"
)

if __name__ == "__main__":
    average = general_average(Lfm25()).astype("<f4")
    OUT.write_bytes(average.tobytes())
    print(f"{len(average)} numbers in {OUT.name}")
