"""
Checks JSON against the platform's own manifest schema, and the values of a call against a tool's inputs.

Python has no JSON Schema checker built in, and this folder should run without installing anything. This one knows
only the keywords that the manifest schema and the mini-apps use. It refuses to run when it meets another one, so a
new rule in the schema can't be skipped without anybody noticing.
"""

import datetime
import json
import math
import re
import sys
import unicodedata
from functools import cache
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[3]
MANIFEST_SCHEMA = json.loads((ROOT / "schema" / "manifest.schema.json").read_text())
MAX_MANIFEST_CHARS = 256 * 1024

_PROSE = {"$schema", "$id", "$defs", "title", "description", "default"}
_TYPES = {"object": dict, "array": list, "string": str, "boolean": bool}


@cache
def _pattern(text: str) -> re.Pattern[str]:
    """Python doesn't know \\p{L} and \\p{N}, so they are written out."""
    for letter in "LN":
        if f"\\p{{{letter}}}" in text:
            text = text.replace(f"\\p{{{letter}}}", _characters(letter))
    return re.compile(re.sub(r"\$$", r"\\Z", text))


@cache
def _characters(kind: str) -> str:
    ranges, start = [], None
    for code in range(sys.maxunicode + 2):
        inside = code <= sys.maxunicode and unicodedata.category(chr(code)).startswith(kind)
        if inside and start is None:
            start = code
        elif not inside and start is not None:
            ranges.append(f"\\U{start:08x}-\\U{code - 1:08x}")
            start = None
    return "".join(ranges)


def _is(value: Any, kind: str) -> bool:
    if kind in ("number", "integer"):
        if type(value) is int and abs(value) > sys.float_info.max:
            return False
        return type(value) in (int, float) and math.isfinite(value) and (kind == "number" or value == int(value))
    return type(value) is _TYPES[kind]


def _is_format(value: str, name: str) -> bool:
    try:
        if name == "date":
            return bool(re.fullmatch(r"\d{4}-\d\d-\d\d", value)) and bool(datetime.date.fromisoformat(value))
        return datetime.datetime.fromisoformat(value).tzinfo is not None
    except ValueError:
        return False


def problems(schema: dict[str, Any], value: Any, place: str = "", root: dict[str, Any] | None = None) -> list[str]:
    """Everything that is wrong with [value]. Empty when it fits [schema]."""
    root = root or schema
    found: list[str] = []

    def check(fine: bool, message: str) -> None:
        if not fine:
            found.append(f"{place or '/'}: {message}")

    for keyword, rule in schema.items():
        match keyword:
            case _ if keyword in _PROSE:
                pass
            case "$ref":
                target = root
                for part in rule.removeprefix("#/").split("/"):
                    target = target[part]
                found += problems(target, value, place, root)
            case "allOf":
                for part in rule:
                    found += problems(part, value, place, root)
            case "type":
                check(_is(value, rule), f"must be {rule}")
            case "const":
                check(value == rule and type(value) is type(rule), f"must be {rule!r}")
            case "enum":
                check(value in rule, f"{value!r} is not one of {rule}")
            case "pattern" if isinstance(value, str):
                check(bool(_pattern(rule).search(value)), f"{value!r} has characters that are not allowed")
            case "format" if isinstance(value, str):
                check(_is_format(value, rule), f"{value!r} is not a {rule}")
            case "minLength" if isinstance(value, str):
                check(len(value) >= rule, "too short")
            case "maxLength" if isinstance(value, str):
                check(len(value) <= rule, f"longer than {rule}")
            case "minimum" if _is(value, "number"):
                check(value >= rule, f"below {rule}")
            case "maximum" if _is(value, "number"):
                check(value <= rule, f"above {rule}")
            case "exclusiveMinimum" if _is(value, "number"):
                check(value > rule, f"not above {rule}")
            case "exclusiveMaximum" if _is(value, "number"):
                check(value < rule, f"not below {rule}")
            case "minItems" if isinstance(value, list):
                check(len(value) >= rule, f"fewer than {rule}")
            case "maxItems" if isinstance(value, list):
                check(len(value) <= rule, f"more than {rule}")
            case "uniqueItems" if isinstance(value, list) and rule:
                check(len({json.dumps(item, sort_keys=True) for item in value}) == len(value), "has something twice")
            case "items" if isinstance(value, list):
                for index, item in enumerate(value):
                    found += problems(rule, item, f"{place}/{index}", root)
            case "required" if isinstance(value, dict):
                for name in rule:
                    check(name in value, f"{name} is missing")
            case "maxProperties" if isinstance(value, dict):
                check(len(value) <= rule, f"more than {rule} fields")
            case "propertyNames" if isinstance(value, dict):
                for name in value:
                    found += problems(rule, name, f"{place}/{name}", root)
            case "properties" if isinstance(value, dict):
                for name, part in rule.items():
                    if name in value:
                        found += problems(part, value[name], f"{place}/{name}", root)
            case "additionalProperties" if isinstance(value, dict):
                for name in value.keys() - schema.get("properties", {}).keys():
                    if rule is False:
                        check(False, f"{name} is not a known field")
                    elif rule is not True:
                        found += problems(rule, value[name], f"{place}/{name}", root)
            case "allOf":
                for part in rule:
                    found += problems(part, value, place, root)
            case "if":
                branch = schema.get("else" if problems(rule, value, place, root) else "then")
                if branch is not None:
                    found += problems(branch, value, place, root)
            case "then" | "else":
                pass  # "if" reads them
            case (
                "pattern"
                | "format"
                | "minLength"
                | "maxLength"
                | "minimum"
                | "maximum"
                | "exclusiveMinimum"
                | "exclusiveMaximum"
                | "minItems"
                | "maxItems"
                | "uniqueItems"
                | "items"
                | "required"
                | "maxProperties"
                | "propertyNames"
                | "properties"
                | "additionalProperties"
            ):
                pass  # it says something about another type
            case _:
                raise ValueError(f"This checker doesn't know the keyword {keyword}")
    return found


def manifest_problems(manifest: dict[str, Any]) -> list[str]:
    """The schema, and the rules that Manifest.kt checks after it."""
    found = problems(MANIFEST_SCHEMA, manifest)
    if found:
        return found
    if len(json.dumps(manifest, ensure_ascii=False)) > MAX_MANIFEST_CHARS:
        found.append("too large")
    tools, types = manifest["tools"], manifest["dataTypes"]
    labels = [tool.get("title") or tool["annotations"].get("title") or tool["name"] for tool in tools]
    for what, words in (
        ("tool names", [tool["name"] for tool in tools]),
        ("tool titles", [" ".join(label.lower().split()) for label in labels]),
        ("data type names", [kind["name"] for kind in types]),
        ("data type titles", [" ".join(kind["title"].lower().split()) for kind in types]),
    ):
        if len(set(words)) != len(words):
            found.append(f"two {what} are the same: {sorted({w for w in words if words.count(w) > 1})}")
    for kind in types:
        fields, needed = kind["schema"].get("properties", {}), kind["schema"].get("required", [])
        for name in kind.get("unique", []):
            field = fields.get(name, {})
            if field.get("type") != "string" or name not in needed or field.get("format") == "date-time":
                found.append(f"{kind['name']} can't be unique by {name}")
    return found
