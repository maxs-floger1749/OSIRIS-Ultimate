# Native Runtime Recovery Audit

## Scope and status

This document records what can be verified from the repository at the
`architecture/multiplatform-foundation` revision
`6c2a5a6d302b593e3c4f950c7da07365bfb0ef58`. It is an audit, not a claim that
the native runtime has been rebuilt or validated.

## Verified Android/Kotlin contract

- Android package and namespace: `com.osiris.ultimate`.
- `MainActivity` declares three JNI entry points:
  - `external fun loadModel(modelPath: String): Boolean`
  - `external fun generate(input: String): String`
  - `external fun unloadModel()`
- The app loads `osiris_jni` with `System.loadLibrary("osiris_jni")`.
- `LocalModelRuntime` wraps these three calls; its public app-facing contract is
  `load(path): Boolean`, `generate(prompt): String`, and `unload()`.
- Model installation validates the GGUF magic bytes and minimum size, then
  relies on the native `loadModel` return value as the runtime compatibility
  check. It preserves/restores the previous model around a failed load.
- Android `minSdk` is 21, `compileSdk` is 36, and Java/Kotlin bytecode target
  is 17.
- The configured Android package currently targets `arm64-v8a` native
  libraries. CI can exclude all `.so` files with
  `-Posiris.ciNoNative=true` for host/emulator smoke testing.

## Native binary inventory

The following files are tracked under
`app/src/main/jniLibs/arm64-v8a/` at the audited revision:

| Library | Size (bytes) |
| --- | ---: |
| `libc++_shared.so` | 1,423,696 |
| `libggml-base.so` | 935,737 |
| `libggml-cpu.so` | 1,105,993 |
| `libggml.so` | 266,665 |
| `libllama-common.so` | 9,454,497 |
| `libllama.so` | 7,090,889 |
| `libosiris_jni.so` | 201,472 |

The repository tree at this revision contains no tracked C/C++ source
(`.c`, `.cc`, `.cpp`, `.h`, `.hpp`), no `CMakeLists.txt`, and no
`Android.mk`/ `Application.mk`. Consequently, the exact upstream
`llama.cpp` revision, build flags, NDK version, exported JNI symbols, and
dependency ABI cannot be established from the checked-in source tree alone.

## Recovery requirements

Before replacing or rebuilding these libraries, obtain or establish all of the
following:

1. Inspect the ELF metadata and dynamic dependencies of each tracked library
   (`file`, `readelf -h -d -Ws`, and `nm -D` where applicable).
2. Inspect `libosiris_jni.so` for the three expected JNI exports, their exact
   mangled names/signatures, and the llama/ggml symbols it imports.
3. Identify the exact llama.cpp source revision compatible with those imports,
   if possible. Do not assume the current upstream revision is ABI-compatible.
4. Pin the Android NDK, CMake version, llama.cpp commit, build options, and
   target ABI in source control.
5. Rebuild all dependent libraries together for `arm64-v8a`; do not mix
   binaries from different llama.cpp/ggml revisions.
6. Add a reproducible CI job that builds the native runtime and packages a
   debug APK with native libraries included.
7. Validate on an ARM64 emulator/device: JNI load, GGUF load, a short
   generation, unload/reload, and rejection of an incompatible model.

## Safe interim behavior

Keep the existing JNI adapter and tracked binaries unchanged until the ABI
inspection and a reproducible replacement build are available. The current
host-side CI path that excludes native libraries is useful for Kotlin/UI
regression checks, but it does not validate the production native runtime.

## Open dependency

The original C++/JNI source may exist outside this repository. If it is
available, it should be audited and restored before attempting a clean-room
reimplementation. If it is not available, reconstruct the bridge against a
pinned llama.cpp revision only after the binary ABI inventory above is complete.
