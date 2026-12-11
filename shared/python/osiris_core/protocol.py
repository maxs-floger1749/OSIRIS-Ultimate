"""Versioned, dependency-free request/response boundary for OSIRIS Core."""

from __future__ import annotations

import json
import re
from typing import Any, Mapping

SCHEMA_VERSION = "1.0"
_MAX_ENVELOPE_BYTES = 1_048_576
_TOKEN = re.compile(r"^[A-Za-z0-9._:-]{1,128}$")
_OPERATION = re.compile(r"^[a-z][a-z0-9_.-]{0,63}$")
_UNSET = object()


class ProtocolError(ValueError):
    """Raised when an untrusted message violates the Core protocol."""


def _json_object(value: Any, label: str) -> dict[str, Any]:
    if not isinstance(value, dict):
        raise ProtocolError(f"{label} must be a JSON object")
    try:
        encoded = json.dumps(value, ensure_ascii=False, allow_nan=False).encode("utf-8")
    except (TypeError, ValueError) as exc:
        raise ProtocolError(f"{label} must contain JSON-compatible values") from exc
    if len(encoded) > _MAX_ENVELOPE_BYTES:
        raise ProtocolError(f"{label} exceeds the 1 MiB size limit")
    return value


def make_request(request_id: str, operation: str, payload: Mapping[str, Any]) -> dict[str, Any]:
    """Build a validated request envelope; payload is data, never executable code."""
    if not isinstance(payload, Mapping):
        raise ProtocolError("payload must be a mapping / JSON object")
    request = {
        "schema_version": SCHEMA_VERSION,
        "request_id": request_id,
        "operation": operation,
        "payload": dict(payload),
    }
    return parse_request(request)


def parse_request(value: Any) -> dict[str, Any]:
    """Validate a request and discard unknown envelope fields for forward safety."""
    request = _json_object(value, "request")
    required = {"schema_version", "request_id", "operation", "payload"}
    missing = required.difference(request)
    if missing:
        raise ProtocolError(f"request is missing fields: {', '.join(sorted(missing))}")
    if request["schema_version"] != SCHEMA_VERSION:
        raise ProtocolError("unsupported schema_version")
    request_id = request["request_id"]
    operation = request["operation"]
    if not isinstance(request_id, str) or not _TOKEN.fullmatch(request_id):
        raise ProtocolError("request_id must be 1-128 safe identifier characters")
    if not isinstance(operation, str) or not _OPERATION.fullmatch(operation):
        raise ProtocolError("operation must be a 1-64 character lowercase operation name")
    payload = request["payload"]
    if not isinstance(payload, dict):
        raise ProtocolError("payload must be a JSON object")
    # Return only known envelope keys. Unknown nested payload keys remain data
    # so independently versioned operations can evolve additively.
    normalized = {key: request[key] for key in required}
    _json_object(normalized, "request")
    return normalized


def make_response(
    request_id: str,
    *,
    result: Any = _UNSET,
    error: Mapping[str, str] | None = None,
) -> dict[str, Any]:
    """Create exactly one success or error response, preserving request identity.

    JSON null is a valid success result; a private sentinel distinguishes it
    from an omitted result argument.
    """
    if not isinstance(request_id, str) or not _TOKEN.fullmatch(request_id):
        raise ProtocolError("request_id must be 1-128 safe identifier characters")
    if (error is None) == (result is _UNSET):
        raise ProtocolError("provide exactly one of result or error")
    if error is not None:
        if set(error) != {"code", "message"}:
            raise ProtocolError("error must contain only code and message")
        code, message = error["code"], error["message"]
        if not isinstance(code, str) or not 1 <= len(code) <= 64:
            raise ProtocolError("error code must be 1-64 characters")
        if not isinstance(message, str) or not 1 <= len(message) <= 512:
            raise ProtocolError("error message must be 1-512 characters")
        response = {"schema_version": SCHEMA_VERSION, "request_id": request_id,
                    "status": "error", "error": {"code": code, "message": message}}
    else:
        response = {"schema_version": SCHEMA_VERSION, "request_id": request_id,
                    "status": "ok", "result": result}
    _json_object(response, "response")
    return response


def make_error(request_id: str, code: str, message: str) -> dict[str, Any]:
    return make_response(request_id, error={"code": code, "message": message})


def validate_response(value: Any) -> dict[str, Any]:
    """Validate a v1 response envelope using the same rules as Android."""
    response = _json_object(value, "response")
    required = {"schema_version", "request_id", "status"}
    missing = required.difference(response)
    if missing:
        raise ProtocolError(f"response is missing fields: {', '.join(sorted(missing))}")
    if response["schema_version"] != SCHEMA_VERSION:
        raise ProtocolError("unsupported schema_version")
    request_id = response["request_id"]
    if not isinstance(request_id, str) or not _TOKEN.fullmatch(request_id):
        raise ProtocolError("request_id must be 1-128 safe identifier characters")
    status = response["status"]
    if status == "ok":
        if set(response) != required | {"result"}:
            raise ProtocolError("success response must contain only result")
        return response
    if status == "error":
        if set(response) != required | {"error"}:
            raise ProtocolError("error response must contain only error")
        error = response["error"]
        if not isinstance(error, dict) or set(error) != {"code", "message"}:
            raise ProtocolError("error must contain only code and message")
        code, message = error["code"], error["message"]
        if not isinstance(code, str) or not 1 <= len(code) <= 64:
            raise ProtocolError("error code must be 1-64 characters")
        if not isinstance(message, str) or not 1 <= len(message) <= 512:
            raise ProtocolError("error message must be 1-512 characters")
        return response
    raise ProtocolError("status must be ok or error")
