import tempfile
import unittest
from pathlib import Path

from osiris_analyst.analyzer import analyze_csv


class AnalyzerTests(unittest.TestCase):
    def write_csv(self, content: str) -> Path:
        temp = tempfile.NamedTemporaryFile(
            mode="w", encoding="utf-8", newline="", suffix=".csv", delete=False
        )
        with temp:
            temp.write(content)
        self.addCleanup(Path(temp.name).unlink, missing_ok=True)
        return Path(temp.name)

    def test_numeric_and_categorical_columns(self) -> None:
        path = self.write_csv(
            "name,score\nAlice,10\nBob,20\nAlice,\n"
        )
        report = analyze_csv(path)
        self.assertEqual(report["row_count"], 3)
        self.assertEqual(report["columns"]["score"]["mean"], 15)
        self.assertEqual(report["columns"]["score"]["missing"], 1)
        self.assertEqual(report["columns"]["name"]["unique"], 2)

    def test_semicolon_delimiter_and_decimal_comma(self) -> None:
        path = self.write_csv("item;value\na;1,5\nb;2,5\n")
        report = analyze_csv(path)
        self.assertEqual(report["columns"]["value"]["mean"], 2.0)

    def test_row_limit(self) -> None:
        path = self.write_csv("value\n1\n2\n")
        with self.assertRaises(ValueError):
            analyze_csv(path, max_rows=1)

    def test_missing_file(self) -> None:
        with self.assertRaises(FileNotFoundError):
            analyze_csv("this-file-does-not-exist.csv")


if __name__ == "__main__":
    unittest.main()
