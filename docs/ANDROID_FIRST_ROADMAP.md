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
- Shared cross-platform fixtures now exercise valid/invalid v1 request and response envelopes in both Kotlin and Python; broader schema-conformance and CSV parity coverage remain.
- The Android CSV Analyst is a bounded Kotlin implementation. It is contract-routed, but it is not the same implementation as the separately tested Python Analyst; parity tests for shared CSV behavior remain future work.
- The JNI/llama.cpp native source and reproducible native build are not present in the repository; the app currently packages prebuilt ARM64 shared libraries. Their provenance and rebuild process remain unresolved.
- GGUF installation now stages and syncs a candidate, checks its minimum size and magic header, preserves the previous model, validates the candidate through the native runtime, and restores/reloads the previous model if candidate loading fails. JVM tests cover successful replacement, failed-load rollback, and invalid-header preservation. Physical ARM64 validation is still required.
- Normal CI runs JVM tests, lint, and emulator instrumentation tests. APK packaging, native-library inspection, and artifact upload are opt-in through manual workflow dispatch; neither CI nor emulator checks prove inference works on physical ARM64 hardware.
- Real-device install, model-load, inference, memory-restart, and voice tests still require a connected ARM64 Android device.

These gaps are explicit Stage 1–3 work, not claims of completed functionality.


## Background task foundation

The durable task-state component is implemented in `BackgroundTaskStore`. It stores each task's goal, explicit permission scope, status, progress, current step, output, retry count, and timestamps in a locally persisted JSON file using staged writes and a backup during replacement. It validates status transitions and requeues records marked RUNNING after process death. JVM tests cover persistence across store recreation, interrupted-task recovery, terminal-state protection, and mandatory permission scope.

WorkManager schedules tasks as unique work, optionally constrained to a connected network, with exponential retry backoff. The worker persists progress and maps pause, resume, cancel, retryable failure, and terminal failure to the task state machine. Startup recovery re-enqueues interrupted work after the Application registers its processor. Task controls are available through both chat commands and a dedicated in-app task screen. The screen lists up to 50 recent tasks, opens their full details and saved output, and exposes pause, resume, cancel, and terminal-task deletion controls. While the list dialog remains open, it refreshes persisted task state every 2.5 seconds and stops polling when dismissed; a manual refresh action is also available. List reads and JSON parsing run on a dedicated single-thread executor, with at most one refresh in flight; only adapter updates are posted to the main thread, and the executor is shut down when the dialog closes. Detail snapshots are loaded from disk on a dialog-scoped executor, and pause/resume/cancel/delete operations run on a separate background executor; controls are configured from the freshly loaded status, view updates and error dialogs are posted to the main thread, and dismissed detail dialogs ignore late read results. The details view remains a snapshot and must be reopened to see later changes. Chat commands for task creation, listing, details, and lifecycle changes also use a dedicated executor; notification-permission prompts and chat rendering return to the main thread. The executor shuts down with the activity, and any queued task not enqueued before activity shutdown is picked up by application startup recovery. This is UI polling, not a foreground progress notification or a guarantee of uninterrupted background execution. Memory command reads and writes (list, remember, forget, and clear after confirmation) also run on the same serialized background executor; chat responses are posted to the main thread only while the Activity remains active.
Chat history is loaded asynchronously during Activity startup. Send, CSV, and voice actions remain unavailable until restoration completes; subsequent transcript appends are queued on the ordered app I/O executor, so a user turn is persisted before the model reads recent conversation context. UI rendering remains on the main thread.
GitHub credential status reads, token verification plus encrypted save, and disconnect cleanup are also dispatched to the app I/O executor; the UI only receives the result. The credential dialog cannot be dismissed mid-verification/save, avoiding an unexpected save after a user cancels the dialog.

OpenAlex/Crossref merging now removes only confirmed DOI duplicates (case-insensitive) and preserves OpenAlex records that lack a DOI; regression tests cover novel, duplicate, and DOI-less records.

A bounded read-only research processor, `WikipediaResearchProcessor`, is registered by `OsirisApplication`. It now includes public Bing Web Search RSS results alongside the Russian Wikipedia API, Crossref scholarly metadata API, and OpenAlex scholarly discovery API. All three requests use fixed HTTPS hosts, bounded response sizes and timeouts, and reject redirects. Wikipedia article links are restricted to its own host; Crossref DOI links are constructed from validated DOI values; OpenAlex records require a canonical OpenAlex work identifier and expose only HTTPS landing-page links. OpenAlex abstract inverted indexes are reconstructed with bounded token/character limits. The output includes web search result titles, snippets, domains and HTTPS links, plus Wikipedia article links and bibliographic metadata (title, authors, year, publisher/source, abstract when available, and DOI). The explicit “найди в интернете” command now creates a persistent background search/research task rather than only opening an external browser. Before a task is created, Android asks the user to confirm that the query may be sent to Bing Web Search, Wikipedia, Crossref and OpenAlex; passwords, tokens, and confidential data must not be included. Crossref and OpenAlex are scholarly catalogues, not proof that a paper's conclusions are correct. If an optional scholarly catalogue is unavailable, results from other sources remain available and the source failure is disclosed. This is bounded four-source search and reference research, not arbitrary page crawling, independent fact verification, an LLM agent, or an autonomous coding engine. Bing results are search leads, not verified claims; users must inspect the linked source pages for context.

Terminal completion and failure notifications are implemented. The app creates a notification channel, requests Android 13+ notification permission when the user starts research, and continues task execution if permission is denied. Instrumentation coverage verifies channel creation. Notifications are sent for terminal outcomes only; there is no ongoing progress notification or foreground service. WorkManager execution remains subject to Android scheduling and process limits.

The local JNI methods and `LlamaCppModelRuntime` callbacks are still owned by `MainActivity`; `onDestroy()` unloads the model. The checked-in repository does not contain the native JNI implementation/source needed to verify or safely relocate its binding. Background research therefore does not run local model inference, and there is no process-stable model owner for general background AI work. Do not treat the current task system as a functioning autonomous coding agent.

Outstanding work includes configurable search-provider selection, safe page extraction, source-quality/fact-checking safeguards, live task-detail refresh and more detailed progress visibility, foreground execution only where justified by Android policy, more lifecycle and device tests, and a process-stable model-runtime design backed by reproducible native source/build provenance.
 
## Interaction model — proactive continuous dialogue and ongoing work

OSIRIS must behave as a conversational partner and task-running assistant, not as a request/response screen that emits one message and then becomes passive.

### Conversation behavior
- Maintain a natural multi-turn dialogue with context from the current conversation and user-approved persistent memory.
- It may proactively continue a conversation when there is a useful next step: ask a focused follow-up, explain a discovery, propose a plan, or report a completed milestone.
- Do not require the user to send a new message merely to receive the next useful update for an already active task.
- Distinguish conversational initiative from unsolicited chatter: no repetitive messages, no fabricated progress, and respect user pause/quiet-hours controls.
- Make it clear when OSIRIS is waiting for a user decision, when it is actively working, and when a task is complete or blocked.

### Ongoing task behavior
- Represent substantial work as a persisted task with a goal, checklist, current step, status, outputs, and any required user decisions.
- After the user approves a task and its permission scope, continue through independent safe steps without asking for confirmation at every step.
- On Android, use platform-appropriate background execution (for example, WorkManager for deferrable work and a foreground service with a visible notification only for genuinely ongoing user-noticeable work). Respect Android background limits, battery restrictions, network availability, and user controls; never promise uninterrupted execution when the OS may stop the process.
- Persist task state and recover safely after process death or device restart. Resume eligible work when execution becomes available.
- Send concise progress/completion/blocker notifications and make the full task log available in the conversation.
- If blocked on credentials, unavailable hardware, ambiguous requirements, destructive actions, or a permission boundary, ask the user a specific question while continuing unrelated safe work where possible.

### Autonomy and safety boundaries
- The user can pause, resume, cancel, or inspect active tasks.
- The user authorizes the task goal and permission scope once; OSIRIS may perform reversible work inside that scope without repeated prompts.
- Code changes are confined to a dedicated working branch and submitted as a pull request with test evidence.
- Never push to `main`, merge a pull request, publish a release, delete user data, spend money, or perform external/destructive actions without explicit approval for that action.
- Report evidence honestly: distinguish static analysis, unit tests, CI, emulator tests, and physical-device validation.

### Acceptance criteria
- A multi-step task continues after its initiating message without requiring another user prompt, within Android's actual execution limits.
- The conversation can receive proactive, relevant progress messages while a task is active, and the user can reply to those messages in the same dialogue.
- Task status and progress survive app/process recreation; eligible tasks resume without duplicating completed steps.
- The user can pause, resume, cancel, and inspect task history.
- Tests cover task-state persistence, process interruption/recovery, duplicate prevention, permission gates, and notification behavior.
- A demo proves the full loop: user assigns a task → OSIRIS confirms scope and plan → continues safe work → reports progress → asks only when blocked or approval is required → presents a tested result.

This interaction model is a product requirement for the Android assistant. It does not imply that the current build already implements autonomous background execution or proactive notifications; those capabilities must be implemented and validated before being marked complete.


## First-party model track — OSIRIS Neural

OSIRIS Neural is a separate first-party model project under `models/osiris_neural`. Its initial experimental profile is a small Llama-compatible decoder Transformer initialized from random weights, with an independently trained byte-level BPE tokenizer and a supervised training pipeline. The Android app now has a model-runtime interface and a model catalog: a selected GGUF whose document name contains `osiris_neural` or `osiris-neural` is stored separately as `osiris_neural.gguf`; other names retain the legacy Qwen fallback path. Both currently use the existing llama.cpp JNI runtime adapter.

**Not yet complete:** no OSIRIS Neural weights have been trained, exported, quantized, or shipped. The training pipeline has corpus validation tests and CI, but a full training run, tokenizer/model quality evaluation, GGUF conversion, and physical ARM64 inference test remain outstanding. The experimental 4-layer profile is a research baseline, not a capable general assistant. Qwen must remain available until OSIRIS Neural passes agreed quality, safety, performance, and device acceptance gates. Training data requires documented rights and provenance; private user data, credentials, and saved memories must not be used without explicit informed consent.


## Bounded web-page retrieval

The Android research processor now fetches at most two of the Bing-discovered pages per query. The fetcher accepts only HTTPS on port 443, rejects credentials and IP-literal/local hostnames, validates every DNS answer before OkHttp connects, and supplies those validated addresses through OkHttp's DNS interface so the connection uses the checked resolution. Redirects are disabled. Responses must be HTML/XHTML and are limited to 1 MB, 15 seconds per call, and 6,000 extracted text characters. Jsoup removes executable, embedded, navigation, and form elements; the original search URL is retained as provenance, and a canonical link is kept only when it remains on the same host.

This is defense in depth, not a complete network sandbox. Android device-level egress controls and real-device adversarial network testing remain necessary. The current pipeline still does not perform cross-source claim verification or LLM synthesis, and fetched page text must be treated as untrusted data rather than instructions.
