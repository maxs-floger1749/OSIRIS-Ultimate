import json
import unittest
from pathlib import Path

from osiris_core import ProtocolError, make_error, make_request, make_response, parse_request, validate_response


class ProtocolTests(unittest.TestCase):
    def test_round_trip_request(self):
        request = make_request("req-1", "analyst.csv", {"path": "report.csv"})
        self.assertEqual(parse_request(request), request)

    def test_unknown_envelope_fields_are_ignored(self):
        request = {"schema_version": "1.0", "request_id": "r1", "operation": "chat.send",
                   "payload": {"text": "hello"}, "future_field": "ignored"}
        self.assertNotIn("future_field", parse_request(request))

    def test_unknown_payload_fields_are_preserved(self):
        request = make_request("r1", "chat.send", {"text": "hello", "extension": 1})
        self.assertEqual(request["payload"]["extension"], 1)

    def test_shared_contract_fixture_is_accepted(self):
        fixture_path = (
            Path(__file__).resolve().parents[2]
            / "contracts" / "v1" / "fixtures" / "request-valid.json"
        )
        request = json.loads(fixture_path.read_text(encoding="utf-8"))
        parsed = parse_request(request)
        self.assertEqual(parsed["request_id"], "fixture-chat-001")
        self.assertEqual(parsed["payload"]["text"], "Привет, OSIRIS")
        self.assertIn("client_extension", parsed["payload"])
        self.assertNotIn("future_envelope_field", parsed)

    def test_shared_unsupported_version_fixture_is_rejected(self):
        fixture_path = (
            Path(__file__).resolve().parents[2]
            / "contracts" / "v1" / "fixtures" / "request-invalid-version.json"
        )
        request = json.loads(fixture_path.read_text(encoding="utf-8"))
        with self.assertRaises(ProtocolError):
            parse_request(request)

    def test_rejects_unsupported_schema(self):
        with self.assertRaises(ProtocolError):
            parse_request({"schema_version": "2.0", "request_id": "r1", "operation": "chat.send", "payload": {}})

    def test_rejects_invalid_operation(self):
        with self.assertRaises(ProtocolError):
            make_request("r1", "../shell", {})

    def test_rejects_non_object_payload(self):
        with self.assertRaises(ProtocolError):
            make_request("r1", "chat.send", [])

    def test_rejects_non_json_values(self):
        with self.assertRaises(ProtocolError):
            make_request("r1", "chat.send", {"bad": object()})

    def test_success_response_preserves_request_id(self):
        response = make_response("r1", result={"text": "done"})
        self.assertEqual(response["request_id"], "r1")
        self.assertEqual(response["status"], "ok")

    def test_null_is_a_valid_success_result(self):
        response = make_response("r1", result=None)
        self.assertEqual(response["status"], "ok")
        self.assertIn("result", response)
        self.assertIsNone(response["result"])

    def test_error_response_is_structured(self):
        response = make_error("r1", "NOT_FOUND", "No such item")
        self.assertEqual(response["error"]["code"], "NOT_FOUND")
        self.assertEqual(response["status"], "error")

    def test_shared_response_fixtures_are_accepted(self):
        fixture_dir = (
            Path(__file__).resolve().parents[2]
            / "contracts" / "v1" / "fixtures"
        )
        success = json.loads((fixture_dir / "response-valid.json").read_text(encoding="utf-8"))
        failure = json.loads((fixture_dir / "response-error.json").read_text(encoding="utf-8"))
        self.assertEqual(validate_response(success)["status"], "ok")
        self.assertEqual(validate_response(failure)["error"]["code"], "MODEL_MISSING")

    def test_shared_invalid_response_fixtures_are_rejected(self):
        fixture_dir = (
            Path(__file__).resolve().parents[2]
            / "contracts" / "v1" / "fixtures"
        )
        for name in ("response-invalid-ambiguous.json", "response-invalid-error.json"):
            with self.subTest(fixture=name):
                value = json.loads((fixture_dir / name).read_text(encoding="utf-8"))
                with self.assertRaises(ProtocolError):
                    validate_response(value)

    def test_response_requires_exactly_one_outcome(self):
        with self.assertRaises(ProtocolError):
            make_response("r1")
        with self.assertRaises(ProtocolError):
            make_response("r1", result="ok", error={"code": "E", "message": "bad"})


if __name__ == "__main__":
    unittest.main()
