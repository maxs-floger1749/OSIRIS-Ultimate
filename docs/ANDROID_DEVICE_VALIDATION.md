# Android real-device validation checklist

This checklist is a release gate, not a substitute for CI. A successful emulator run or APK packaging check does not prove that the prebuilt ARM64 JNI runtime can load a model and generate text on physical hardware.

## Test record

Record before testing:

- Date and tester:
- Device model:
- Android version / API level:
- `adb shell getprop ro.product.cpu.abi` result:
- Available RAM and free storage:
- APK commit SHA and artifact:
- GGUF model name, quantization, and file size:

## Installation and native runtime

- [ ] Install the CI-built APK on an ARM64 device.
- [ ] Confirm the app launches and remains usable if JNI loading fails.
- [ ] Confirm the status reports JNI connected on a supported device.
- [ ] Select a known-compatible GGUF model through the document picker.
- [ ] Confirm a non-GGUF file is rejected with a readable error.
- [ ] Confirm replacing a previously installed model is atomic: an invalid or interrupted replacement must not delete the working model.
- [ ] Confirm model copying/loading completes without freezing the UI.
- [ ] Send a short Russian prompt and verify a non-empty generated response.
- [ ] Background and resume the app after model load; confirm the session remains stable.
- [ ] Close and relaunch the app; confirm there is no native crash.
- [ ] Record any native linker, llama.cpp, or out-of-memory errors from logcat.

## Chat and local data

- [ ] Send user and assistant messages and verify both appear in history.
- [ ] Force-stop and relaunch; verify history is restored.
- [ ] Save a harmless fact using `запомни: ...`.
- [ ] Read facts using `память`, then remove one using `забудь: ...`.
- [ ] Relaunch and verify the remaining facts persist.
- [ ] Verify `/forget-all` clears the explicit memory.
- [ ] Confirm history and memory are excluded from cloud backup and device transfer.
- [ ] Confirm the GGUF model and temporary model file are excluded from cloud backup and device transfer.

## Voice

- [ ] Test Russian speech recognition when a recognizer is installed.
- [ ] Test behavior when no speech-recognition activity is available.
- [ ] Test Russian text-to-speech when an offline Russian voice is installed.
- [ ] Test graceful behavior when Russian TTS data or voice is unavailable.

## CSV Analyst

- [ ] Analyze a small UTF-8 CSV with numeric and categorical columns.
- [ ] Analyze a semicolon-delimited CSV and a quoted-field CSV.
- [ ] Confirm missing values are counted and formulas are not executed.
- [ ] Try malformed quoting and confirm a readable error is shown.
- [ ] Try a file over the documented 512 KiB limit and confirm it is rejected.
- [ ] Confirm the UI remains responsive during analysis.

## Evidence and sign-off

Attach the APK SHA-256, test record, relevant logcat excerpts, and pass/fail notes for every item. Any failed critical item blocks Stage 3 sign-off. Do not mark the device gate passed based only on screenshots or CI logs.
