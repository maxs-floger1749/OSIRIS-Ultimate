# OSIRIS engineering log

Purpose: prevent repeated work, preserve verified fixes, and keep an auditable record of implementation, failures, and resolutions.

## Mandatory pre-work check

Before every new implementation or debugging pass:

1. Read this file from the current working branch.
2. Check the latest branch commits and changed paths.
3. Search the code and tests for the requested behavior, related symbols, and existing fixes.
4. Check current GitHub Actions runs before repeating a test or changing code. Reuse an in-progress or completed result when it applies to the exact commit and workflow.
5. If the behavior is already implemented, do not implement it again. Reproduce the reported defect first and make only a targeted correction.
6. After work, append the date/time (UTC), scope, files, commit, test evidence, errors, resolution, and remaining risks here in the same change.
7. Never report a test as passed unless its completed run says success. Distinguish CI, emulator, and physical-device validation.

Keep entries append-only where practical. Update an issue's status rather than silently deleting it. This log is the project memory for engineering work; it does not replace source tests or the roadmap.

## Current baseline — 2026-12-11 UTC

Branch: `architecture/multiplatform-foundation`

Latest implementation commit at log creation: `a0dd17fd038d65727f1896dafb6e74d048767c47`.

PR #1 remains open and draft; it has not been merged. The `main` branch is not a work target.

### Recent completed work

| Commit | Change | Recorded result |
|---|---|---|
| `a0dd17f` | Moved memory list/save/update/forget/clear operations to the serialized background executor; UI messages return to main thread and are suppressed after Activity shutdown. | Code pushed; Android CI was still running at last check. |
| `767753f` | Moved task details, task lifecycle actions, and task chat commands off the UI thread; lifecycle updates return to main thread. | PR Android unit-test step subsequently reported success for this commit; full Android job still needed checking at that time. |
| `149938b` | Moved task-list disk refresh off the main thread; avoids overlapping refresh and handles executor shutdown races. | Previously pushed and CI checked; not a physical-device validation. |
| `e626d0d` | Added automatic refresh of the background task list. | Implemented. |
| `c73a415` | Isolated terminal-notification instrumentation cases. | Test isolation adjustment. |
| `c5a6df0` | Fixed notification ID reuse race in tests. | Follow-up test fix. |
| `788132b` | Clarified empty task list and added deletion confirmation. | UI fix. |
| `e95df23` | Added dedicated background task management screen. | Feature implemented. |
| `70f00f5` | Added Crossref scholarly-publication metadata alongside Russian Wikipedia research. | Implemented with bounded response parsing and tests; Crossref is a catalogue, not proof of research conclusions. |
| `3dabcd3` | Made research search URL builder JVM-testable. | Testability fix. |

### Errors, resolutions, and regressions to avoid

- **Task list/detail/action I/O on UI thread:** disk reads and task state operations could block rendering. **Resolution:** dedicated serialized executors; post view changes to main thread; stop executors on lifecycle shutdown.
- **Memory operations on UI thread:** SharedPreferences/JSON reads and writes for `/memory`, `/remember`, `/forget`, and `/forget-all` could block rendering. **Resolution:** route all four operation types through the same background executor; guard posted UI response against Activity shutdown.
- **Notification ID reuse race in instrumentation:** tests could collide when notification identifiers were reused. **Resolution:** follow-up test fix in `c5a6df0`; instrumentation cases were further isolated in `c73a415`. Do not reintroduce shared notification IDs in parallel tests.
- **Research URL builder testability:** URL construction was difficult to test on the JVM while tied to platform behavior. **Resolution:** extracted/made builder JVM-testable in `3dabcd3`.
- **Task refresh overlap and shutdown race:** repeated polling/manual refresh could overlap, and dialog closure could race executor submission. **Resolution:** single-flight refresh guard, dialog-scoped executor, and rejection handling in `149938b`.

Only these failures/fixes are documented as verified from the repository history and current project notes. Add exact stack traces and reproduction steps when a future failure actually occurs; do not invent error details.

### Validation currently pending / known limitations

- Commit `a0dd17f`: Android CI PR run `48872727090` was in progress at last inspection. Unit tests were in progress; lint, APK build, native-runtime package verification, artifact upload, and emulator smoke tests had not yet run.
- For `a0dd17f`, Shared Core CI, Neural CI, and Desktop Analyst CI were completed successfully; Android result is not yet established.
- The CI workflow normally runs tests/lint/emulator checks; APK packaging and native-library inspection are opt-in through manual workflow dispatch. Do not claim a final APK exists unless an artifact is actually produced.
- Physical ARM64 device checks (install, JNI load, real GGUF inference, voice, restart/persistence) remain unverified.
- Native JNI/llama.cpp source and reproducible native build provenance are absent; only prebuilt ARM64 shared libraries are packaged. Do not claim the native runtime can be rebuilt from this repository.
- Broader response-schema fixtures, Kotlin/Python CSV parity, and real-device validation remain roadmap gaps.
- Background tasks use WorkManager and persisted state; this is not proof of uninterrupted foreground service execution, autonomous web research, or background local-LLM inference.

## Work entries

### 2026-12-11 — Establish project work log

- Added this separate log file to make pre-work duplicate checks and post-work evidence mandatory.
- Files: `docs/engineering-log/WORK_LOG.md`.
- Commit: recorded in Git history after this entry is committed.
- Verification: repository tree and recent commit history inspected before creating the log; latest Android workflow state checked.
- Errors encountered in this logging task: none recorded.
- Next: check the latest Android CI result for `a0dd17f`, then continue with the next uncompleted roadmap item. Do not repeat already-completed background-I/O work unless a reproduced defect requires it.


### 2026-12-11 — Move chat-history work off the UI thread

- Pre-work check: reread this log, inspected current branch head and roadmap, searched `MainActivity`, `ChatHistoryStore`, and existing chat-history tests. The store already bounded and validated transcripts, but `onCreate()` called `load()` synchronously and `addMessage()` performed JSON selection/serialization on the UI thread.
- Change: startup transcript loading now runs on the ordered app I/O executor. Send, CSV, and voice controls are disabled until history restoration completes. Transcript appends are queued on that same single-thread executor; this preserves the ordering guarantee that a user's turn is persisted before the subsequent model request reads recent context. UI rendering and status changes remain on the main thread.
- Files: `app/src/main/java/com/osiris/ultimate/MainActivity.kt`, `docs/ANDROID_FIRST_ROADMAP.md`, `docs/engineering-log/WORK_LOG.md`.
- Commit: this log entry is included in the commit that introduces the change; see the containing Git commit for its exact SHA.
- Verification: source-level anchor checks passed while applying the change; no local Android SDK/checkout is available in this session. CI must validate compilation, unit tests, lint, and emulator smoke tests before this is called verified.
- Errors encountered: none during the source transformation. No test result is claimed yet.
- Regression guard: do not move history append to an independent executor without preserving write-before-generation ordering; that can cause the model to read stale conversation context. Do not enable chat controls before the initial history load callback completes.
- Remaining risks: SharedPreferences `apply()` writes to disk asynchronously by platform design; this change moves JSON parsing/serialization off the UI thread but does not add a transactional database or guarantee fsync durability for each chat turn.


### 2026-12-11 — Move GitHub credential storage work off the UI thread

- Pre-work check: reread the engineering log and inspected the current `MainActivity` call sites plus `GitHubTokenStore`. Network API calls already ran on the app executor, but `/github status` performed Keystore decryption/file reads on the UI thread, `/github disconnect` deleted credential files and a Keystore alias on the UI thread, and successful token verification returned to the UI before encrypted save.
- Change prepared: route status read, disconnect cleanup, and token verification plus encrypted save through the app I/O executor. The credential dialog disables cancellation while the user-confirmed verification/save transaction is active; a closing Activity prevents the save. Errors restore the dialog controls and remain visible to the user.
- Files: `app/src/main/java/com/osiris/ultimate/MainActivity.kt`, `docs/ANDROID_FIRST_ROADMAP.md`, `docs/engineering-log/WORK_LOG.md`.
- Commit: included in the commit that records this entry; exact SHA is available in Git history.
- Verification: source-level replacement anchors passed. Android CI for commit `0fa714b` was still running unit tests at the time of this entry; no result is claimed for the prepared change.
- Errors encountered: first patch attempt used the prepared (not-yet-committed) source as though it were already on the branch and correctly aborted without changing repository state; the patch was reapplied against the actual branch source.
- Regression guard: never decrypt, write, or delete GitHub credentials/Keystore aliases from the main thread. Keep token strings out of chat history and logs. Do not let a dialog cancel during the explicit verification/save transaction.
- Remaining risks: credential operations still share the app's single-thread executor with model and GitHub network work; long-running model inference can delay them, though it does not block the UI.


### 2026-12-11 — Add shared response-envelope conformance fixtures

- Pre-work check: reread the engineering log and inspected the v1 response JSON Schema, Kotlin `CoreProtocol.validateResponse`, Python protocol module, and both existing test suites. Kotlin already validated response envelopes; Python only constructed them, and shared fixtures covered requests but not responses.
- Change prepared: add Python `validate_response` with Kotlin-equivalent success/error exclusivity, request-ID, error-shape, field, and size validation; export it; add shared success, structured-error, ambiguous-outcome, and malformed-error fixtures; consume those fixtures from both Kotlin and Python tests; update the roadmap.
- Files: `shared/python/osiris_core/protocol.py`, `shared/python/osiris_core/__init__.py`, `shared/python/tests/test_protocol.py`, `app/src/test/java/com/osiris/ultimate/CoreProtocolTest.kt`, four response fixture JSON files, `docs/ANDROID_FIRST_ROADMAP.md`, `docs/engineering-log/WORK_LOG.md`.
- Commit: pushed to `architecture/multiplatform-foundation` as `c86136c1ba20f1a61035d202cee51397c3e2119a` after confirming the branch still pointed to its expected parent `9415b7532c12cd654601d7e7878225bfe39cf1ae`; update used an expected-SHA check and non-force ref update.
- Verification after push: PR #1 head matches the new commit; PR remains open/draft/unmerged; `main` remains at `313e5968e0c87a61430e98ee6106f1952344f0ab`. New Android, Shared Core, and Desktop Analyst CI runs were created and are pending/in progress. The previous Android run was cancelled by the workflow concurrency policy after the new commit; no CI result for this commit is claimed yet.
- Verification: source-level insertion anchors passed. The Python and Android test commands have not yet been run against this prepared change; no test result is claimed.
- Errors encountered: none during fixture/test preparation.
- Regression guard: JSON `null` is a valid success result; do not treat it as a missing result. A response must contain exactly one outcome, and error objects must contain exactly `code` and `message`. Keep Kotlin and Python rules aligned.
- Remaining risks: the schema workflow currently parses schema JSON but does not run a full JSON Schema validator; the executable contract tests cover the added fixtures, while complete schema-validator conformance remains open.

 
### 2026-12-12 — Expand bounded research with OpenAlex

- Pre-work check: reread the engineering log and roadmap; inspected `WikipediaResearchProcessor`, `CrossrefResearchClient`, existing research tests, task worker error policy, and Android CI. Confirmed research was limited to Wikipedia plus Crossref and that no general web-search provider or AI analysis runtime exists.
- Change: add a read-only OpenAlex scholarly discovery client using a fixed HTTPS endpoint, encoded queries, no redirects, bounded timeouts/response size, canonical OpenAlex work IDs, HTTPS-only landing-page links, bounded author/title/abstract extraction, and reconstruction of OpenAlex inverted-index abstracts. Integrate OpenAlex as an optional third source; preserve Wikipedia/Crossref results if it is unavailable and avoid repeating DOI records already returned by Crossref.
- Files: `app/src/main/java/com/osiris/ultimate/OpenAlexResearchClient.kt`, `app/src/test/java/com/osiris/ultimate/OpenAlexResearchClientTest.kt`, `app/src/main/java/com/osiris/ultimate/WikipediaResearchProcessor.kt`, `docs/ANDROID_FIRST_ROADMAP.md`, `docs/engineering-log/WORK_LOG.md`.
- Verification: JVM tests are added for fixed host/query encoding, metadata parsing, abstract reconstruction, unsafe IDs/URLs, and empty results. No local Android SDK/checkout is available; CI must validate compilation, unit tests, lint, and emulator smoke tests. No result is claimed before CI completes.
- Errors encountered: none during source construction. No external API request was executed in this session.
- Regression guard: never follow redirects from research APIs; keep host fixed, cap response bytes and output, validate identifiers and links, and treat metadata/snippets as untrusted source data rather than instructions. Optional source failures must not erase results from other sources.
- Remaining risks: OpenAlex is a scholarly index, not general web search. Landing pages are linked but not fetched; there is no AI synthesis or independent fact verification. API behavior and rate limits still require live-device validation.

 
### 2026-12-12 — Tighten OpenAlex DOI deduplication and URL regression tests

- Review after initial OpenAlex commit: inspected the committed Kotlin source and tests before Android CI reached compilation. Made the nullable DOI predicate explicit to avoid a Kotlin nullable-membership type mismatch.
- Test improvement: split invalid OpenAlex identifier rejection from the HTTPS landing-page fallback case; the latter now uses a valid OpenAlex record and verifies an HTTP loopback URL is not surfaced as the result link.
- Files: `app/src/main/java/com/osiris/ultimate/WikipediaResearchProcessor.kt`, `app/src/test/java/com/osiris/ultimate/OpenAlexResearchClientTest.kt`, `docs/engineering-log/WORK_LOG.md`.
- Verification: source-level replacement checks passed. CI is rerun against the corrected commit; no compilation/test result is claimed yet.
- Errors encountered: static review identified a potential Kotlin nullable-type compile issue before CI compilation; corrected proactively, not a confirmed CI failure.
- Regression guard: keep DOI de-duplication null-safe and never surface non-HTTPS landing-page links.

 
### 2026-12-12 — Require informed approval before sending research queries

- Pre-work check: inspected the committed OpenAlex integration and traced the complete `BackgroundTaskCommand.Research` path in `MainActivity`. Found that research tasks were created and scheduled immediately, while the stored permission scope described only Wikipedia and did not disclose that the query is sent to public APIs.
- Change: show a confirmation dialog before creating/scheduling a research task. The dialog names Wikipedia, Crossref, and OpenAlex, explains that the query is sent to those services, warns against secrets/personal/confidential data, and states that access is read-only. Cancellation creates no task. The persisted permission scope and command help now match the three sources. Corrected the OpenAlex source comment so it does not incorrectly claim that no user data is sent.
- Files: `app/src/main/java/com/osiris/ultimate/MainActivity.kt`, `app/src/main/java/com/osiris/ultimate/OpenAlexResearchClient.kt`, `docs/ANDROID_FIRST_ROADMAP.md`, `docs/engineering-log/WORK_LOG.md`.
- Verification: source-level anchor checks passed. Android CI will validate compilation, unit tests, lint, and emulator smoke tests; no result is claimed yet.
- Errors encountered: code review found a consent/disclosure mismatch before this change; no user query was sent by this session.
- Regression guard: never create or enqueue a research task before the user approves external query sharing. Keep stored permission scope and help text synchronized with the actual source list.
- Remaining risks: public research APIs receive the query text. The current module still does not fetch arbitrary web pages or perform LLM synthesis.


### 2026-12-12 — Fix OpenAlex/Crossref duplicate filtering

- Pre-work check: reread the engineering log; verified the current branch head, PR state, main SHA, latest Android CI steps, and the exact research processor/client/tests. Confirmed this defect was not already recorded as fixed.
- Finding: the OpenAlex merge used an inverted filter predicate: it discarded records without a DOI and novel DOI records, while retaining records already present in Crossref.
- Change: extract a pure excludeCrossrefDuplicates function. It removes only records whose non-null DOI already exists in Crossref (case-insensitive), while preserving novel DOI records and records without a DOI. Add regression tests for all three cases and case-insensitive matching.
- Files: app/src/main/java/com/osiris/ultimate/OpenAlexResearchClient.kt, app/src/main/java/com/osiris/ultimate/WikipediaResearchProcessor.kt, app/src/test/java/com/osiris/ultimate/OpenAlexResearchClientTest.kt, docs/ANDROID_FIRST_ROADMAP.md, docs/engineering-log/WORK_LOG.md.
- Verification: source-level anchors and patch construction passed. No local checkout/Android SDK is available; CI must run Kotlin tests, lint, and emulator smoke tests. No test success is claimed before CI completes.
- Errors encountered: none during patch preparation. The incorrect predicate was a code-review finding, not a reported runtime crash.
- Regression guard: OpenAlex must keep unique scholarly records even when DOI metadata is missing; DOI de-duplication must be case-insensitive and must remove only confirmed Crossref duplicates.
- Remaining risks: this fixes scholarly catalogue merging only. General web search, arbitrary page extraction, AI synthesis, and independent claim verification are still not implemented.


### 2026-12-12 — Fix Android API 21 compatibility in OpenAlex abstract parsing

- Pre-work check: reviewed the previous Android CI job logs and the current OpenAlex parser. Android unit tests passed, but lint failed because Java Map.putIfAbsent requires API 24 while the app supports API 21.
- Change: replace Map.putIfAbsent with an equivalent containsKey/indexed-assignment sequence supported by the minimum Android API. The existing inverted-index reconstruction test exercises the behavior.
- Files: app/src/main/java/com/osiris/ultimate/OpenAlexResearchClient.kt, docs/engineering-log/WORK_LOG.md.
- Verification: the exact lint finding is confirmed from CI logs; source replacement anchor passed. The new CI run must confirm lint and unit tests after this fix.
- Errors encountered: Android lint failure on API compatibility; no runtime failure reported.
- Regression guard: preserve first-seen word at each abstract token position and do not introduce Java APIs newer than minSdk 21 without desugaring or a guarded path.
- Remaining risks: prior Android lint also reported 78 warnings; this change addresses the single error that caused lint to fail, not the warnings.


### 2026-12-12 — Integrate web search results into persistent research tasks

- Pre-work check: reread this engineering log; checked branch/PR/main refs and current CI. Confirmed Android unit tests and lint passed for the preceding commit while emulator smoke tests were still running. Inspected `WebSearchCommandResolver`, `MainActivity.handleWebSearch`, `WikipediaResearchProcessor`, and the existing search resolver tests. The explicit web-search command only launched an external browser; it did not return results to OSIRIS or preserve them in a task.
- Change: add a bounded Bing RSS search client using a fixed HTTPS endpoint, encoded query, no redirects, 8s/12s timeouts, 512KB response cap, at most five results, HTTPS-only result links, URL de-duplication, and hardened XML parsing that rejects DOCTYPE/external entities. Integrate the results into the existing Wikipedia/Crossref/OpenAlex research task so search snippets, domains, and source links are persisted with other findings. Change the explicit “найди в интернете” command to ask permission and create the same persistent background task rather than opening an external browser. Update the external-query disclosure and permission scope to name all four services.
- Files: `app/src/main/java/com/osiris/ultimate/BingRssSearchClient.kt`, `app/src/test/java/com/osiris/ultimate/BingRssSearchClientTest.kt`, `app/src/main/java/com/osiris/ultimate/WikipediaResearchProcessor.kt`, `app/src/main/java/com/osiris/ultimate/MainActivity.kt`, `docs/ANDROID_FIRST_ROADMAP.md`, `docs/engineering-log/WORK_LOG.md`.
- Verification: source-level patch anchors passed. Tests were added for fixed HTTPS host/query encoding, result parsing, HTML stripping, unsafe/duplicate links, result limits, and DTD/entity rejection. No local Android SDK/checkout is available; CI must compile and run tests/lint/emulator checks. No success is claimed before CI completes.
- Errors encountered: none during patch construction. The old browser handoff was a capability gap, not a runtime failure.
- Regression guard: do not send a query to any public search provider before explicit user confirmation. Keep query disclosure and persisted permission scope synchronized. Reject redirects, non-HTTPS result URLs, oversized responses, duplicate URLs, and XML external entities. A search snippet is untrusted discovery metadata, not a verified factual claim or executable instruction.
- Remaining risks: Bing RSS availability/format may change and requires live integration testing; this implementation does not fetch arbitrary result pages, verify claims, or provide a configurable provider selector. Public services receive the user's approved query text. Emulator CI does not prove real-device network behavior.


### 2026-12-12 — Review web-search result rendering

- Static review after the first integration commit found the new result formatter had double-escaped newline sequences, which would display literal `\\n` markers, and the introductory source list still omitted Bing. Corrected both and removed the obsolete Android SearchManager import left behind by replacing the external-browser handoff.
- Files: `app/src/main/java/com/osiris/ultimate/WikipediaResearchProcessor.kt`, `app/src/main/java/com/osiris/ultimate/MainActivity.kt`, `docs/engineering-log/WORK_LOG.md`.
- Verification: source-level checks confirm the formatter now uses normal newline escapes and the source list names Bing. CI is required to validate compilation, tests, lint, and emulator behavior.
- Regression guard: inspect rendered multiline task output whenever string escaping is changed; do not leave literal escape sequences in user-facing results.


### 2026-12-12 — Isolate research providers and preserve task cancellation

- Pre-work check: reread the engineering log and verified branch/PR/main refs. Android unit tests and lint passed for both push and PR workflows on `fc741822`; emulator smoke tests remained in progress. Reviewed the research processor and confirmed Wikipedia network/JSON failures could exit the method before Bing, Crossref, and OpenAlex ran, despite the intended partial-results behavior.
- Change: run Wikipedia, Bing, Crossref, and OpenAlex as independent source operations. A failed provider now contributes an explicit unavailable message while successful providers still produce results. If every provider fails, preserve the existing task failure/retry behavior, preferring a retryable provider exception. Add a shared result wrapper that captures ordinary provider exceptions but rethrows coroutine cancellation so a cancelled WorkManager task is not accidentally converted into a successful partial result. Add JVM tests for ordinary provider failure and cancellation propagation.
- Files: `app/src/main/java/com/osiris/ultimate/ResearchSourceExecution.kt`, `app/src/main/java/com/osiris/ultimate/WikipediaResearchProcessor.kt`, `app/src/test/java/com/osiris/ultimate/WikipediaResearchProcessorTest.kt`, `docs/engineering-log/WORK_LOG.md`.
- Verification: patch anchors and structural checks passed. CI must validate Kotlin compilation, unit tests, lint, and emulator smoke tests. No local Android SDK/checkout is available; no CI success is claimed for this new commit yet.
- Errors encountered: none during patch creation. The provider coupling was a code-review finding, not a reported production incident.
- Regression guard: each research provider must be attempted independently; one provider outage must not suppress other sources. Coroutine cancellation must propagate. If all providers fail, do not report a successful research result; keep retryable failures retryable.
- Remaining risks: source operations are still sequential and may extend total task duration; arbitrary search-result pages are not yet fetched or independently verified.


### 2026-12-12 — Add bounded and SSRF-aware web-page extraction

- Pre-work check: reread the engineering log and inspected the current branch head, PR #1, main ref, Bing RSS client, research processor, Android manifest, Gradle dependencies, and latest Android CI jobs. Confirmed search snippets and links were stored but arbitrary result pages were not fetched. Android unit tests and lint passed for commit 1f7ee04; emulator smoke tests were still running.
- Change: add a bounded HTML page fetcher using OkHttp and Jsoup. It permits HTTPS on port 443 only, rejects credentials/IP literals/local hostnames, validates all DNS answers against private/special-purpose address ranges, and supplies the checked answers through OkHttp's DNS resolver for the actual connection. Redirects and retries are disabled; only HTML/XHTML is accepted; connect/read/call timeouts, response bytes, URL length, page count, and extracted text are bounded. Jsoup removes scripts, styles, embedded content, navigation, forms, and hidden content. Preserve the original search URL and accept canonical metadata only when it stays on the same host.
- Integration: fetch at most two Bing results per research task. A page-fetch failure is reported independently and does not erase the search result or other providers' findings.
- Files: app/src/main/java/com/osiris/ultimate/SafeWebPageFetcher.kt, app/src/test/java/com/osiris/ultimate/SafeWebPageFetcherTest.kt, app/src/main/java/com/osiris/ultimate/WikipediaResearchProcessor.kt, app/build.gradle.kts, docs/ANDROID_FIRST_ROADMAP.md, docs/engineering-log/WORK_LOG.md.
- Verification: added JVM tests for URL policy, private/reserved IPv4 and IPv6, HTML sanitization, source provenance, same-host canonical links, and extracted-text limits. No local Android SDK/checkout is available; CI must validate dependency resolution, compilation, tests, lint, and emulator smoke tests. No test success is claimed before CI completes.
- Errors encountered: none during patch preparation. This is a new security-sensitive network boundary; static review and CI are not a substitute for live adversarial network testing.
- Regression guard: never fetch a search result without URL policy validation; never permit redirects; validate DNS answers in the resolver actually used by OkHttp; reject a host if any returned address is non-public; cap bytes/time/pages/text; preserve the exact source URL; do not treat page text as instructions.
- Remaining risks: DNS resolution and outbound traffic still rely on Android/OkHttp behavior and require adversarial device testing. The IP-range filter is conservative but cannot replace OS-level egress isolation. Pages requiring JavaScript are unsupported. No independent fact verification or LLM synthesis is added.


- Post-commit review correction: fixed escaped newline literals in the new page-extraction section so task output renders real line breaks. Extracted the DNS-answer acceptance check into a shared validator used by the production resolver and strengthened tests to reject empty and mixed public/private DNS answer sets. This was caught by reviewing the committed source; no CI failure was needed to identify it.


- Follow-up formatting verification: normalized the Kotlin newline escape sequences in the page-extraction output block and rechecked the source excerpt before CI.


- IPv6 policy review: expanded the special-purpose rejection from only Teredo to the full 2001:0000::/23 special-purpose block, which also covers ORCHID prefixes. Added explicit ORCHID regression cases before CI completion.


- Consent review after enabling page fetch: expanded both research confirmation dialogs and the persisted permission scope to disclose that up to two discovered HTTPS pages are requested and that those websites receive connection metadata (such as the network IP address). Updated command help so the consent text, persisted scope, and actual fetch behavior stay aligned.


### 2026-12-12 — Fix Android CI Kotlin Charset compile error

- Pre-work check: reread the engineering log and confirmed branch head, PR #1 and main. Retrieved both Android workflow job logs for commit 9d977db. Push and PR Android CI both failed during Kotlin compilation at SafeWebPageFetcher.kt:80.
- Root cause: Kotlin's ByteArray.toString overload accepts a Charset, but the new fetcher passed Charsets.UTF_8.name() (a String). This differs from ByteArrayOutputStream.toString(String), which does accept a charset name.
- Fix: pass Charsets.UTF_8 directly to ByteArray.toString.
- Verification: source anchor confirms the incorrect overload was replaced. New push/PR Android CI runs must validate compile, tests, lint, APK build, native runtime packaging and emulator smoke tests. The failing commit's Android CI is explicitly recorded as failed; no success is claimed.
- Regression guard: distinguish ByteArray.toString(Charset) from ByteArrayOutputStream.toString(String); run Android compilation after introducing byte decoding code.
- Files: app/src/main/java/com/osiris/ultimate/SafeWebPageFetcher.kt, docs/engineering-log/WORK_LOG.md.



### 2026-12-12 — Correct OkHttp DNS test doubles after Android CI failure

- Pre-work check: reread the engineering log, verified branch head `4c1b7a95a7ce8e7eaea00f24d7daf9c23424e584`, checked both Android workflow runs for that exact commit, and inspected the failing test and production fetcher.
- CI evidence: push run `48884186151` and PR run `48884207829` both failed at `:app:compileDebugUnitTestKotlin`. Kotlin reported that `okhttp3.Dns` is an interface without constructors at test lines 13 and 105, followed by type-inference and unresolved `lookup` errors.
- Root cause: tests used Kotlin SAM-constructor syntax (`Dns { ... }`) for OkHttp's ordinary interface; it is not a Kotlin `fun interface`.
- Fix: replace both lambda constructions with explicit `object : Dns` implementations overriding `lookup(hostname: String)`.
- Files: `app/src/test/java/com/osiris/ultimate/SafeWebPageFetcherTest.kt`, `docs/engineering-log/WORK_LOG.md`.
- Verification: patch anchors confirmed both invalid constructions were replaced. No local Gradle/Android SDK execution is available here; a new Android CI run is required. The previous two Android runs remain recorded as failures; no success is claimed.
- Regression guard: implement OkHttp `Dns` test doubles as anonymous objects unless the library type is explicitly declared as a Kotlin `fun interface`.
- Next: wait for Android unit-test compilation and then complete the planned chat URL-linkification change only after this baseline is green.



### 2026-12-12 — Make web sources clickable in assistant chat messages

- Pre-work check: reread the engineering log and inspected the exact chat message renderer. Confirmed research results include plain source URLs and the assistant message is rendered as a TextView. Verified branch head `35df18a0d53b587246f4f785aa83d1d74f5274a4`, PR head alignment, and unchanged main before editing.
- Change: assistant messages now pass through Android Linkify's WEB_URLS matcher and use LinkMovementMethod when URLSpan links are present. Links receive a contrasting color. User messages are not auto-linkified. WEB_URLS is used instead of generic URI matching so arbitrary schemes are not made clickable.
- Files: `app/src/main/java/com/osiris/ultimate/MainActivity.kt`, `docs/engineering-log/WORK_LOG.md`.
- Verification: source-level anchor checks passed; the change is awaiting Android CI compilation/lint and emulator smoke tests. No local Android build is available. The baseline unit-test and lint steps for commit `35df18a` passed, but its emulator smoke tests were still running at patch time.
- Regression guard: only assistant text is linkified; use WEB_URLS rather than ALL; set LinkMovementMethod only when URLSpan spans exist.
- Remaining risks: device/browser handoff has not yet been exercised on a physical Android device; no claim of successful external browser launch until smoke/device testing confirms it.
