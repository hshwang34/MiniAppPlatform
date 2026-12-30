"""
The embedding model, behind the same small interface as `by_meaning.Embedder`. The model file is not in the
repository. It is read from `.models/`, which git ignores (see README.md for where it comes from).

Run with the environment in `.venv` (Python 3.12; see requirements.txt).
Vectors are kept in `.cache/`, so that a second run doesn't compute them again.
"""

import hashlib
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
MODELS, CACHE = HERE / ".models", HERE / ".cache"


class Remembering:
    """Keeps every vector on disk under the model's name and the exact text."""

    name = ""

    def _compute(self, texts: list[str]) -> list[np.ndarray]:
        raise NotImplementedError

    def _prepared(self, phrase: str, kind: str) -> str:
        return phrase

    def embed(self, phrases: list[str], kind: str = "document") -> list[np.ndarray]:
        if not hasattr(self, "_known"):
            path = CACHE / f"{self.name}.npz"
            saved = np.load(path) if path.exists() else {"keys": [], "vectors": []}
            self._known = dict(zip(saved["keys"].tolist() if path.exists() else [], saved["vectors"], strict=True))
        texts = [self._prepared(phrase, kind) for phrase in phrases]
        keys = [hashlib.sha256(text.encode()).hexdigest()[:24] for text in texts]
        new = {key: text for key, text in zip(keys, texts, strict=True) if key not in self._known}
        if new:
            for key, vector in zip(new, self._compute(list(new.values())), strict=True):
                self._known[key] = np.asarray(vector, dtype=np.float32)
            if len(new) > 50:  # single requests are quick, so only large lots are kept
                CACHE.mkdir(exist_ok=True)
                np.savez(
                    CACHE / f"{self.name}.npz",
                    keys=np.array(list(self._known)),
                    vectors=np.stack(list(self._known.values())),
                )
        return [self._known[key] for key in keys]


class Lfm25(Remembering):
    """LFM2.5-Embedding-350M, 11 languages, 1024 numbers. The same file runs on a phone with LiteRT-LM."""

    name = "lfm25-embedding-350m-wi8fc"
    file = MODELS / "lfm25-embedding" / "LFM2.5-Embedding-350M_wi8fc.litertlm"

    def __init__(self) -> None:
        self._engine = None

    def _prepared(self, phrase: str, kind: str) -> str:
        return f"{kind}: {phrase}"  # the model was trained with these two prefixes

    def _compute(self, texts: list[str]) -> list[np.ndarray]:
        import litert_lm
        from litert_lm.embedding_engine import EmbeddingEngine

        if self._engine is None:
            self._engine = EmbeddingEngine(str(self.file), backend=litert_lm.Backend.CPU())
        return [np.asarray(self._engine.compute_embedding(text).embedding) for text in texts]
