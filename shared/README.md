# Shared interfaces

This directory defines the platform-neutral boundary between Android, desktop, and OSIRIS Core.

## Version 1 protocol

- JSON request and response schemas live in `contracts/v1/`.
- The dependency-free Python reference implementation lives in `python/osiris_core/`.
- Requests carry `schema_version`, `request_id`, `operation`, and an object `payload`.
- Responses echo `request_id` and contain exactly one success result or structured error.
- Unknown envelope fields are ignored; operation payload extensions remain data.
- Envelopes are limited to 1 MiB. Identifiers and operation names are validated.
- Untrusted text and file contents are data, never executable instructions.
- Credentials and access tokens must never be included in payload logs.

## Compatibility

Prefer additive optional fields. Breaking changes require a new schema version. Clients must reject unsupported major schema versions and safely ignore unknown optional fields. Platform clients may implement the same contract in their native language; the Python module is the executable reference implementation and test oracle.

## Tests

Run the reference contract tests from the repository root:

```sh
PYTHONPATH=shared/python python -m unittest discover -s shared/python/tests -v
```

The `OSIRIS Shared Core CI` workflow validates the JSON documents and runs these tests on pushes and pull requests.
