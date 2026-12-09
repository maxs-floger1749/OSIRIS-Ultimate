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

    def test_whitespace_in_headers_is_normalized(self) -> None:
        path = self.write_csv(" name , score \nAlice,10\nBob,20\n")
        report = analyze_csv(path)
        self.assertEqual(report["columns"]["score"]["mean"], 15)
        self.assertEqual(report["columns"]["name"]["unique"], 2)

    def test_mixed_numeric_and_text_column_is_categorical(self) -> None:
        path = self.write_csv("value\n10\nnot available\n20\n")
        column = analyze_csv(path)["columns"]["value"]
        self.assertEqual(column["kind"], "categorical")
        self.assertEqual(column["count"], 3)
        self.assertEqual(column["unique"], 3)


    def test_formula_like_cells_are_data_not_executed(self) -> None:
        path = self.write_csv('value\n"=1+1"\n"@SUM(A1:A2)"\n')
        column = analyze_csv(path)["columns"]["value"]
        self.assertEqual(column["kind"], "categorical")
        self.assertEqual(column["count"], 2)
        self.assertEqual(column["unique"], 2)

    def test_empty_data_rows_are_reported(self) -> None:
        path = self.write_csv("name,score\n,,\nAlice,\n")
        report = analyze_csv(path)
        self.assertEqual(report["row_count"], 2)
        self.assertEqual(report["columns"]["score"]["missing"], 2)

    def test_duplicate_headers_after_trimming_are_rejected(self) -> None:
        path = self.write_csv("score, score \n10,20\n")
        with self.assertRaisesRegex(ValueError, "unique"):
            analyze_csv(path)

    def test_empty_header_is_rejected(self) -> None:
        path = self.write_csv("name,\nAlice,10\n")
        with self.assertRaisesRegex(ValueError, "must not be empty"):
            analyze_csv(path)

    def test_rows_with_more_fields_than_header_are_rejected(self) -> None:
        path = self.write_csv("name,score\nAlice,10,unexpected\n")
        with self.assertRaisesRegex(ValueError, "more fields"):
            analyze_csv(path)

    def test_large_finite_numbers_do_not_overflow_statistics(self) -> None:
        path = self.write_csv("value\n1e308\n1e308\n")
        column = analyze_csv(path)["columns"]["value"]
        self.assertEqual(column["mean"], 1e308)
        self.assertEqual(column["median"], 1e308)
        self.assertEqual(column["sample_stddev"], 0.0)

    def test_median_of_large_opposite_values_is_finite(self) -> None:
        path = self.write_csv("value\n-1e308\n1e308\n")
        column = analyze_csv(path)["columns"]["value"]
        self.assertEqual(column["median"], 0.0)
        self.assertEqual(column["mean"], 0.0)


if __name__ == "__main__":
    unittest.main()
