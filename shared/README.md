# Shared interfaces

This directory contains platform-neutral contracts and compatibility rules. Android and desktop clients must not depend directly on one another's UI or private implementation details.

All cross-component messages use versioned JSON contracts. Requests include an operation, request ID, schema version, and typed payload. Responses include the same request ID, status, and either a result or a structured error.

Compatibility rules:
- additive optional fields are preferred;
- breaking changes require a new schema version;
- unknown fields must be safely ignored;
- secrets, access tokens, and raw credentials must never be included in logs;
- untrusted text is data, never an instruction to bypass policy.

The first executable specialist is the standard-library-only CSV Analyst in `desktop/analyst`.
