"""Safe, dependency-free descriptive analysis for CSV files."""

from __future__ import annotations

import csv
import math
from collections import Counter
from pathlib import Path
from statistics import mean, median, stdev
from typing import Any


def _number(value: str) -> float | None:
    text = value.strip()
    if not text:
        return None
    try:
        result = float(text.replace(",", "."))
    except ValueError:
        return None
    return result if math.isfinite(result) else None


def analyze_csv(path: str | Path, *, max_rows: int = 100_000) -> dict[str, Any]:
    """Analyze a CSV without evaluating formulas or executing file content."""
    source = Path(path)
    if not source.is_file():
        raise FileNotFoundError(f"CSV file not found: {source}")
    if max_rows < 1:
        raise ValueError("max_rows must be positive")

    with source.open("r", encoding="utf-8-sig", newline="") as stream:
        sample = stream.read(8192)
        stream.seek(0)
        try:
            dialect = csv.Sniffer().sniff(sample, delimiters=",;\t|")
        except csv.Error:
            dialect = csv.excel

        reader = csv.DictReader(stream, dialect=dialect)
        original_headers = reader.fieldnames
        if not original_headers:
            raise ValueError("CSV must contain a header row")

        # Normalize headers before reading rows so whitespace does not make
        # DictReader lookups silently return missing values.
        columns = [name.strip() if name else "" for name in original_headers]
        if any(not name for name in columns):
            raise ValueError("CSV column names must not be empty")
        if len(set(columns)) != len(columns):
            raise ValueError("CSV column names must be unique after trimming whitespace")
        reader.fieldnames = columns

        numeric_values: dict[str, list[float]] = {name: [] for name in columns}
        observed_values: dict[str, Counter[str]] = {name: Counter() for name in columns}
        missing: Counter[str] = Counter()
        row_count = 0

        for row in reader:
            row_count += 1
            if row_count > max_rows:
                raise ValueError(f"CSV exceeds the {max_rows} row safety limit")
            for name in columns:
                raw = row.get(name)
                value = "" if raw is None else str(raw).strip()
                if not value:
                    missing[name] += 1
                    continue

                observed_values[name][value] += 1
                number = _number(value)
                if number is not None:
                    numeric_values[name].append(number)

    result_columns: dict[str, Any] = {}
    for name in columns:
        values = numeric_values[name]
        observed_count = sum(observed_values[name].values())

        # A mixed column is categorical: silently excluding its text cells
        # from numeric statistics would produce misleading counts and means.
        if observed_count > 0 and len(values) == observed_count:
            result_columns[name] = {
                "kind": "numeric",
                "count": observed_count,
                "missing": missing[name],
                "min": min(values),
                "max": max(values),
                "mean": mean(values),
                "median": median(values),
                "sample_stddev": stdev(values) if len(values) > 1 else None,
            }
        else:
            result_columns[name] = {
                "kind": "categorical",
                "count": observed_count,
                "missing": missing[name],
                "unique": len(observed_values[name]),
                "top_values": [
                    {"value": value, "count": count}
                    for value, count in observed_values[name].most_common(10)
                ],
            }

    return {
        "schema_version": "1.0",
        "source_name": source.name,
        "row_count": row_count,
        "column_count": len(columns),
        "columns": result_columns,
        "limitations": [
            "CSV values are treated as data; formulas and macros are never executed.",
            "Numeric parsing uses a decimal point or decimal comma.",
            "This report describes the supplied rows and does not establish causation.",
        ],
    }
