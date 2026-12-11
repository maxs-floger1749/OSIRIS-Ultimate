"""Train OSIRIS Neural from random initialization; no base weights are fetched."""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from .data import load_jsonl


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--train", required=True)
    parser.add_argument("--validation", required=True)
    parser.add_argument("--output", required=True)
    parser.add_argument("--epochs", type=float, default=3.0)
    parser.add_argument("--batch-size", type=int, default=2)
    parser.add_argument("--learning-rate", type=float, default=3e-4)
    parser.add_argument("--seed", type=int, default=1749)
    args = parser.parse_args()

    # Heavy ML dependencies are imported only for actual training. CI can test
    # corpus validation without downloading PyTorch or pretrained model weights.
    import torch
    from tokenizers import ByteLevelBPETokenizer
    from transformers import (
        DataCollatorForLanguageModeling,
        LlamaConfig,
        LlamaForCausalLM,
        PreTrainedTokenizerFast,
        Trainer,
        TrainingArguments,
    )

    torch.manual_seed(args.seed)
    train_texts = load_jsonl(args.train)
    validation_texts = load_jsonl(args.validation)
    output = Path(args.output)
    output.mkdir(parents=True, exist_ok=True)

    tokenizer_builder = ByteLevelBPETokenizer()
    tokenizer_builder.train_from_iterator(
        train_texts,
        vocab_size=8192,
        min_frequency=2,
        special_tokens=["<pad>", "<s>", "</s>", "<unk>"],
    )
    tokenizer_dir = output / "tokenizer"
    tokenizer_dir.mkdir(exist_ok=True)
    tokenizer_builder.save_model(str(tokenizer_dir))
    tokenizer = PreTrainedTokenizerFast(
        tokenizer_object=tokenizer_builder._tokenizer,
        bos_token="<s>",
        eos_token="</s>",
        unk_token="<unk>",
        pad_token="<pad>",
        model_max_length=2048,
    )

    config_path = Path(__file__).parents[2] / "model_config.json"
    config_data = json.loads(config_path.read_text(encoding="utf-8"))
    config_data["vocab_size"] = len(tokenizer)
    config_data["bos_token_id"] = tokenizer.bos_token_id
    config_data["eos_token_id"] = tokenizer.eos_token_id
    config_data["pad_token_id"] = tokenizer.pad_token_id
    config = LlamaConfig(**config_data)
    model = LlamaForCausalLM(config)  # Random initialization; never from_pretrained().

    class TextDataset(torch.utils.data.Dataset):
        def __init__(self, texts: list[str]):
            self.rows = tokenizer(
                texts, truncation=True, max_length=2048, padding=False
            )

        def __len__(self) -> int:
            return len(self.rows["input_ids"])

        def __getitem__(self, index: int) -> dict[str, list[int]]:
            return {key: value[index] for key, value in self.rows.items()}

    training_args = TrainingArguments(
        output_dir=str(output / "checkpoints"),
        num_train_epochs=args.epochs,
        per_device_train_batch_size=args.batch_size,
        per_device_eval_batch_size=args.batch_size,
        learning_rate=args.learning_rate,
        weight_decay=0.1,
        evaluation_strategy="epoch",
        save_strategy="epoch",
        logging_steps=20,
        seed=args.seed,
        report_to=[],
    )
    trainer = Trainer(
        model=model,
        args=training_args,
        train_dataset=TextDataset(train_texts),
        eval_dataset=TextDataset(validation_texts),
        data_collator=DataCollatorForLanguageModeling(tokenizer=tokenizer, mlm=False),
    )
    trainer.train()
    checkpoint = output / "checkpoint"
    model.save_pretrained(checkpoint, safe_serialization=True)
    tokenizer.save_pretrained(checkpoint)
    (output / "training_manifest.json").write_text(
        json.dumps(
            {
                "model": "OSIRIS Neural",
                "version": "0.1.0",
                "seed": args.seed,
                "train_samples": len(train_texts),
                "validation_samples": len(validation_texts),
                "architecture": config.to_dict(),
                "note": "Random initialization; record dataset provenance and checkpoint hashes separately.",
            },
            indent=2,
        ),
        encoding="utf-8",
    )


if __name__ == "__main__":
    main()
