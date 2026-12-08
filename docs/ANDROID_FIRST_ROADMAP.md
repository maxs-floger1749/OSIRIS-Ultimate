# OSIRIS Android-first delivery roadmap

## Product decision

Android is the first complete, supported OSIRIS client. The system must be usable on Android through Stage 3 inclusive before desktop becomes a delivery dependency. Desktop development follows on the same versioned contracts and portable core; it must not delay the Android-first release.

"Works" means more than a successful Gradle build. Each stage has functional acceptance criteria, automated checks, and an explicit device-validation gate. A CI-built APK is not considered device-runtime proof.

## Stage 1 — Android foundation

**Goal:** a reliable installable Android shell with a working local inference path.

Acceptance criteria:
- The app installs, launches, and survives process/activity recreation without losing its local chat history.
- The JNI runtime is packaged for the declared Android ABI and loads successfully.
- The user can select a compatible local GGUF model, load it off the main thread, send a prompt, receive a generated response, and unload safely.
- Errors such as missing native libraries, invalid model files, out-of-memory conditions, and interrupted loading are shown without crashing the chat UI.
- The APK is built in CI; unit tests and APK content/ABI checks pass.
- A release candidate is installed and exercised on a real ARM64 Android device. Emulator/device coverage is recorded separately from CI.

## Stage 2 — Shared core contract used by Android

**Goal:** Android is an actual client of the shared, versioned protocol, not merely a repository containing schemas beside unrelated Android code.

Acceptance criteria:
- Kotlin request/response envelope models and validation match the v1 JSON schemas.
- Android routes conversation operations through a Core boundary; UI code does not construct provider-specific or specialist-specific prompts.
- Contract tests cover valid requests, malformed envelopes, unsupported versions, unknown optional fields, oversized payloads, and structured errors.
- The Python reference implementation and Kotlin implementation pass the same contract fixtures.
- The contract remains transport-neutral so a desktop client can use it later without changing Android behavior.

## Stage 3 — Useful, safe Android assistant

**Goal:** a coherent Android-first assistant that is useful without a PC or a cloud account.

Acceptance criteria:
- Local model chat works end-to-end on a supported ARM64 device.
- Chat history and explicitly managed long-term memory persist across app restarts; users can inspect, add, update, and delete facts.
- Memory is bounded, validated, excluded from device backup by default, and never treats saved text as trusted instructions.
- Russian text input, speech recognition, and speech output degrade gracefully when device services are unavailable.
- The Android Analyst workflow is available in-app and uses the same shared request/response contract; CSV input is bounded and treated as data, never executed.
- Model loading, generation, cancellation/activity shutdown, and storage failures are handled without blocking the UI or corrupting user data.
- Permission boundaries and user confirmations exist before any external or destructive tool action. No arbitrary shell execution or unrestricted device control.
- Automated CI passes, and a documented real-device test checklist passes on the supported Android configuration.

## After Stage 3 — Desktop and expansion

Only after Stage 3 acceptance is met do we make the desktop app a delivery target. The desktop runtime will reuse the v1 contracts, memory semantics, task model, and safety policy while providing platform-specific UI and model adapters.

Later work may add secure device sync, remote model providers, background voice, more specialist agents, and the isolated Experimental Lab. These are not prerequisites for the first Android-first release.

## Current implementation snapshot

The repository currently has an Android Kotlin UI with a prebuilt arm64-v8a JNI/llama.cpp runtime, local model selection, chat history, explicit local memory, speech input/output, versioned JSON contracts with a Python reference implementation, an Android Core dispatcher, and an in-app Kotlin CSV Analyst workflow. Chat and CSV operations now pass through the Android dispatcher, and the model adapter plus bounded memory-context assembly are kept behind a chat service rather than embedded in UI rendering code.

Not yet proven complete:
- Cross-platform fixtures currently exercise the v1 request envelope; response fixtures and broader schema-conformance coverage still need to be added.
- The Android CSV Analyst is a bounded Kotlin implementation. It is contract-routed, but it is not the same implementation as the separately tested Python Analyst; parity tests for shared CSV behavior remain future work.
- The JNI/llama.cpp native source and reproducible native build are not present in the repository; the app currently packages prebuilt ARM64 shared libraries. Their provenance and rebuild process remain unresolved.
- CI builds and statically verifies the production APK, but emulator smoke tests and packaging checks cannot prove inference works on physical ARM64 hardware.
- Real-device install, model-load, inference, memory-restart, and voice tests still require a connected ARM64 Android device.

These gaps are explicit Stage 1–3 work, not claims of completed functionality.
