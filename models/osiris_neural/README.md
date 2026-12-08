# OSIRIS Neural

OSIRIS Neural is a first-party, separately versioned language model project. It is not a renamed Qwen checkpoint and does not contain third-party pretrained weights.

## Initial model profile

- Architecture: decoder-only Llama-compatible Transformer, initialized from a fresh random seed.
- Initial research profile: 4 layers, 4 attention heads, 4 KV heads, hidden size 256, context 2048, vocabulary 8192.
- Training: supervised next-token training on an explicitly curated, licensed corpus.
- Tokenizer: independently trained byte-level BPE tokenizer.
- Android format: GGUF produced from the trained Hugging Face checkpoint using a pinned llama.cpp converter.
- Runtime: the existing Android llama.cpp JNI bridge can load a compatible OSIRIS Neural GGUF alongside other supported GGUF models. The model file is separate; Qwen is retained as a fallback until OSIRIS passes quality and device gates.

This is a small experimental starting architecture, not a competitive general-purpose assistant yet. No model weights are checked into Git. Training requires a suitable machine and an intentionally prepared dataset.

## Data rules

Training data must be owned, licensed, public-domain, or otherwise explicitly permitted for model training. Do not include passwords, API keys, personal records, private conversations, or user memory without explicit informed consent. Keep a provenance manifest for every dataset. The training pipeline accepts JSONL records with a text string and rejects empty, oversized, and obvious credential-bearing samples.

## Train

Use Python 3.11 and install requirements-train.txt. Prepare train.jsonl and validation.jsonl as UTF-8 JSON Lines files.

    python -m venv .venv
    . .venv/bin/activate
    pip install -r requirements-train.txt
    pip install -e .
    python -m osiris_neural.train --train train.jsonl --validation validation.jsonl --output output/osiris-neural-v0

Training starts from random initialization. It does not silently download a base model.

## Android export

1. Pin and clone a reviewed llama.cpp revision.
2. Convert the resulting Hugging Face checkpoint with that revision's convert_hf_to_gguf.py.
3. Quantize to a device-appropriate GGUF format.
4. Run tokenizer, perplexity, instruction-following, Russian-language, safety, and regression evaluations.
5. Import the resulting osiris_neural-*.gguf into the Android app. The runtime adapter uses the existing llama.cpp JNI ABI.
6. Validate load, generation, memory pressure, cancellation, and thermal behavior on a physical ARM64 device.

The conversion command and exact llama.cpp revision must be recorded with each release artifact. Do not label the model production-ready based on a successful export or CI build alone.

## Versioning

Model source/config version, tokenizer version, dataset manifest, training seed, training code revision, checkpoint hash, GGUF hash, quantization, and evaluation report are all part of a model release. Keep weights and datasets out of Git unless there is an explicit storage/licensing decision.
