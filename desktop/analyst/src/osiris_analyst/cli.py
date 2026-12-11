"""Command-line entry point for OSIRIS Analyst."""

from __future__ import annotations

import argparse
import json
import sys

from .analyzer import analyze_csv


def main() -> int:
    parser = argparse.ArgumentParser(
        prog="osiris-analyze",
        description="Analyze a CSV file locally and print a JSON report.",
    )
    parser.add_argument("csv_file", help="Path to the input CSV file")
    parser.add_argument("--max-rows", type=int, default=100_000)
    args = parser.parse_args()

    try:
        report = analyze_csv(args.csv_file, max_rows=args.max_rows)
    except (OSError, UnicodeError, ValueError) as error:
        print(json.dumps({"error": str(error)}, ensure_ascii=False), file=sys.stderr)
        return 2

    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
