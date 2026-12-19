#!/usr/bin/env python3
"""Generate a tiny synthetic GGUF model for Novamp adapter host tests.

The fixture is a 1-layer, 64-dimension "llama" architecture model with
random F32 weights (deterministic under --seed) and the vocabulary copied
from the pinned llama.cpp repository's own test vocab file
(models/ggml-vocab-llama-spm.gguf, MIT licensed, shipped with llama.cpp).

It exists so adapter tests can exercise real load/generate/cancel/unload
paths WITHOUT downloading any external model. Output is a local build
artifact and must never be committed to the repository.

Tensor shapes follow llama_model_llama::load_arch_tensors() in the pinned
llama.cpp source. The output.weight tensor is intentionally omitted: the
pinned source ties it to token_embd.weight when absent.
"""

import argparse
import sys
from pathlib import Path


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gguf-py", required=True,
                        help="path to the pinned llama.cpp gguf-py package directory")
    parser.add_argument("--vocab-gguf", required=True,
                        help="path to models/ggml-vocab-llama-spm.gguf of the pinned checkout")
    parser.add_argument("--output", required=True, help="output .gguf path")
    parser.add_argument("--seed", type=int, default=20261219)
    args = parser.parse_args()

    sys.path.insert(0, args.gguf_py)
    import numpy as np
    from gguf import GGUFReader, GGUFValueType, GGUFWriter

    reader = GGUFReader(args.vocab_gguf)
    tokens_field = reader.fields.get("tokenizer.ggml.tokens")
    scores_field = reader.fields.get("tokenizer.ggml.scores")
    types_field = reader.fields.get("tokenizer.ggml.token_type")
    if tokens_field is None or scores_field is None or types_field is None:
        print("error: vocab gguf is missing tokenizer arrays", file=sys.stderr)
        return 2

    tokens = [t.decode("utf-8") if isinstance(t, bytes) else t
              for t in tokens_field.contents()]
    scores = [float(s) for s in np.asarray(scores_field.contents(), dtype=np.float32)]
    token_types = [int(t) for t in np.asarray(types_field.contents(), dtype=np.int32)]
    n_vocab = len(tokens)
    if n_vocab < 256 or not (len(scores) == len(token_types) == n_vocab):
        print(f"error: unexpected vocab arrays (n={n_vocab}, "
              f"scores={len(scores)}, types={len(token_types)})", file=sys.stderr)
        return 2

    # Tiny geometry: 1 block, small hidden size, small feed-forward.
    n_embd = 64
    n_head = 2
    head_dim = n_embd // n_head  # 32
    n_ff = 128
    n_layer = 1
    n_ctx = 512

    rng = np.random.default_rng(args.seed)

    def weights(*shape: int) -> np.ndarray:
        return rng.normal(0.0, 0.05, size=shape).astype(np.float32)

    out_path = Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)

    w = GGUFWriter(str(out_path), arch="llama")
    w.add_name("novamp-tiny-test")
    w.add_file_type(0)  # LLAMA_FTYPE_ALL_F32

    # Required / meaningful llama hparams for the pinned loader.
    w.add_uint32("llama.context_length", n_ctx)
    w.add_uint32("llama.block_count", n_layer)
    w.add_uint32("llama.embedding_length", n_embd)
    w.add_uint32("llama.feed_forward_length", n_ff)
    w.add_uint32("llama.attention.head_count", n_head)
    w.add_uint32("llama.attention.head_count_kv", n_head)
    w.add_uint32("llama.attention.key_length", head_dim)
    w.add_uint32("llama.attention.value_length", head_dim)
    w.add_uint32("llama.rope.dimension_count", head_dim)
    w.add_float32("llama.attention.layer_norm_rms_epsilon", 1e-5)
    w.add_uint32("llama.vocab_size", n_vocab)

    # Vocabulary copied verbatim from the pinned repo's SPM test vocab.
    w.add_string("tokenizer.ggml.model", "llama")
    w.add_string("tokenizer.ggml.pre", "default")
    w.add_array("tokenizer.ggml.tokens", tokens)
    w.add_key_value("tokenizer.ggml.scores", scores,
                    GGUFValueType.ARRAY, GGUFValueType.FLOAT32)
    w.add_key_value("tokenizer.ggml.token_type", token_types,
                    GGUFValueType.ARRAY, GGUFValueType.INT32)
    w.add_uint32("tokenizer.ggml.bos_token_id", 1)
    w.add_uint32("tokenizer.ggml.eos_token_id", 2)
    w.add_uint32("tokenizer.ggml.unknown_token_id", 0)
    w.add_bool("tokenizer.ggml.add_bos_token", True)
    w.add_bool("tokenizer.ggml.add_eos_token", False)

    # Tensors required by llama_model_llama::load_arch_tensors() for 1 block.
    # GGUF stores dimensions reversed relative to numpy shapes.
    w.add_tensor("token_embd.weight", weights(n_vocab, n_embd))     # {n_embd, n_vocab}
    w.add_tensor("output_norm.weight", weights(n_embd))             # {n_embd}
    # output.weight omitted -> tied to token_embd.weight by the loader.
    w.add_tensor("blk.0.attn_norm.weight", weights(n_embd))
    w.add_tensor("blk.0.attn_q.weight", weights(n_embd, n_embd))
    w.add_tensor("blk.0.attn_k.weight", weights(head_dim * n_head, n_embd))
    w.add_tensor("blk.0.attn_v.weight", weights(head_dim * n_head, n_embd))
    w.add_tensor("blk.0.attn_output.weight", weights(n_embd, head_dim * n_head))
    w.add_tensor("blk.0.ffn_norm.weight", weights(n_embd))
    w.add_tensor("blk.0.ffn_gate.weight", weights(n_ff, n_embd))
    w.add_tensor("blk.0.ffn_down.weight", weights(n_embd, n_ff))
    w.add_tensor("blk.0.ffn_up.weight", weights(n_ff, n_embd))

    w.write_header_to_file()
    w.write_kv_data_to_file()
    w.write_tensors_to_file()
    w.close()

    size = out_path.stat().st_size
    print(f"wrote {out_path} ({size} bytes, {n_vocab} tokens, seed={args.seed})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
