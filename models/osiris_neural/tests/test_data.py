import json
import tempfile
import unittest
from pathlib import Path

from osiris_neural.data import is_eligible_text, load_jsonl


class CorpusValidationTests(unittest.TestCase):
    def test_rejects_empty_non_string_and_oversized_samples(self):
        self.assertFalse(is_eligible_text("  "))
        self.assertFalse(is_eligible_text(None))
        self.assertFalse(is_eligible_text("x" * 16_001))
        self.assertTrue(is_eligible_text("Привет, OSIRIS"))

    def test_rejects_obvious_credentials(self):
        self.assertFalse(is_eligible_text("api_key=abc123"))
        self.assertFalse(is_eligible_text("token ghp_" + "A" * 30))

    def test_loads_unique_valid_jsonl_records(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "train.jsonl"
            rows = [
                {"text": "Первый пример"},
                {"text": "Первый пример"},
                {"text": "password: hunter2"},
                {"text": "Второй пример"},
            ]
            path.write_text(
                "\n".join(json.dumps(row, ensure_ascii=False) for row in rows),
                encoding="utf-8",
            )
            self.assertEqual(load_jsonl(path), ["Первый пример", "Второй пример"])

    def test_malformed_json_fails_with_line_number(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "bad.jsonl"
            path.write_text('{"text":"ok"}\n{bad json}\n', encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "line 2"):
                load_jsonl(path)


if __name__ == "__main__":
    unittest.main()
