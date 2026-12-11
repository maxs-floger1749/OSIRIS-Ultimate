"""Conservative corpus loading helpers for OSIRIS Neural training."""
from __future__ import annotations

import json
import re
from pathlib import Path

MAX_SAMPLE_CHARS = 16_000
_CREDENTIAL_PATTERNS = (
    re.compile(r"(?i)\b(api[_-]?key|access[_-]?token|password|secret)\s*[:=]\s*\S+"),
    re.compile(r"\bgh[pousr]_[A-Za-z0-9]{20,}\b"),
    re.compile(r"\bsk-[A-Za-z0-9_-]{20,}\b"),
)


def is_eligible_text(value: object) -> bool:
    if not isinstance(value, str):
        return False
    text = value.strip()
    if not text or len(text) > MAX_SAMPLE_CHARS:
        return False
    return not any(pattern.search(text) for pattern in _CREDENTIAL_PATTERNS)


def load_jsonl(path: str | Path) -> list[str]:
    """Load unique, eligible {"text": ...} records; fail on malformed JSON."""
    samples: list[str] = []
    seen: set[str] = set()
    with Path(path).open("r", encoding="utf-8") as source:
        for line_number, line in enumerate(source, start=1):
            if not line.strip():
                continue
            try:
                record = json.loads(line)
            except json.JSONDecodeError as error:
                raise ValueError(f"Invalid JSON on line {line_number}") from error
            if not isinstance(record, dict) or not is_eligible_text(record.get("text")):
                continue
            text = record["text"].strip()
            if text not in seen:
                seen.add(text)
                samples.append(text)
    if not samples:
        raise ValueError("No eligible training samples found")
    return samples
