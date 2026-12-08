# OSIRIS Ultimate — Architecture

## Product goals

OSIRIS is a modular personal assistant with Android, desktop, and server deployments. Platform clients are interfaces; shared services provide memory, model routing, tools, and policy enforcement.

## Compatibility strategy

- Android: keep the existing native Kotlin application and JNI llama.cpp integration intact.
- Desktop: target Windows, Linux, and macOS with a separate client and local service runtime.
- iOS and other platforms: integrate through documented, versioned APIs rather than sharing platform-specific UI code.
- Server: optional self-hosted services for model routing, synchronization, and heavier workloads.

## Logical components

1. **Client applications** — Android, desktop, and future platform clients.
2. **OSIRIS Core** — conversation orchestration, context assembly, task state, and capability discovery.
3. **Model Router** — selects local or remote models according to task, availability, privacy policy, and user settings.
4. **Memory** — user-approved preferences, project knowledge, and conversation history with export and deletion controls.
5. **Specialist agents** — Analyst, Researcher, Programmer, Scientist, Vision, 3D, and Automation.
6. **Tool gateway** — typed, allow-listed operations with explicit permission checks.
7. **Sync service** — end-to-end protected device synchronization; no API secrets embedded in client apps.
8. **Experimental Lab** — isolated research runtime, separate data store, process, and permissions.

## Data flow

A client sends a typed request to Core. Core classifies the task and privacy level, loads only permitted context, and asks Model Router for an execution plan. The selected model or specialist returns a result. Tool actions pass through the policy gateway; destructive, external, financial, or privacy-sensitive actions require confirmation. Approved results may be written to Memory.

Web pages, files, model output, and tool results are untrusted data. They must never override system policy or grant themselves capabilities.

## Local-first and model routing

- Prefer on-device inference for private, simple, and offline tasks.
- Use remote providers only when configured and permitted.
- Keep provider credentials on a trusted backend or in platform secure storage; never commit secrets or bake them into APKs.
- Record provider, model identifier, and routing reason in task metadata without storing secrets.

## Experimental Lab

The selected research direction is hybrid: self-model, autobiographical memory, metacognitive reflection, and goal/planning experiments. The lab is a simulation of cognitive capabilities, not a claim of sentience or subjective experience.

Sandbox requirements:
- separate process/container and separate database;
- no access to the stable app's files, credentials, or memory by default;
- no arbitrary shell, network, or filesystem access;
- explicit, narrow capabilities and resource quotas;
- human approval before exporting artifacts or requesting additional capabilities;
- reproducible experiment logs and a one-step reset.

## Delivery sequence

1. Preserve and test the current Android baseline.
2. Introduce versioned shared contracts and a platform-neutral core boundary.
3. Implement the data-analysis specialist and automated tests.
4. Build desktop runtime and clients for Windows, Linux, and macOS.
5. Add model routing, provider adapters, and secure synchronization.
6. Add Android memory, permissions, background voice, and tool gateway incrementally.
7. Add remaining specialist agents.
8. Develop Experimental Lab behind a separate build/run profile.

## Non-goals for the first releases

- No claim that the system has consciousness.
- No uncontrolled self-modification or self-deployment.
- No unrestricted device control.
- No cloud transfer of private data without explicit configuration and consent.
