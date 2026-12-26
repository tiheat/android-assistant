#!/usr/bin/env python3
"""Treina o modelo microWakeWord "oi lume" (MixedNet, streaming, quantizado int8).

Escreve o YAML de treino em $WW_DATA/runs/<nome>/training_parameters.yaml e chama
`python -m microwakeword.model_train_eval` (pacote microWakeWord, Apache-2.0).

Uso: python -I train.py --name v1 [--steps 20000] [--neg-weight 20] [--train 0]
     python -I train.py --name v5 --recipe configs/v5.yaml [--init-from v3]   (v5, issue #91)

--recipe troca a lista de conjuntos de features (e pesos) pela do arquivo YAML; --init-from copia o
checkpoint (`restore/`) de outro run para começar dos pesos dele (ajuste fino).
"""
import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path

import yaml

DATA = Path(os.environ.get("WW_DATA", Path.home() / ".cache" / "lume-wakeword"))
FEAT = DATA / "features"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--name", required=True)
    ap.add_argument("--steps", type=int, default=20000)
    ap.add_argument("--neg-weight", type=float, default=20)
    ap.add_argument("--adv-weight", type=float, default=4.0, help="sampling_weight das frases adversariais")
    ap.add_argument("--lr", type=float, default=0.001)
    ap.add_argument("--target-faph", type=float, default=0.5)
    ap.add_argument("--train", type=int, default=1)
    ap.add_argument("--specaug", type=int, default=0, help="1 liga SpecAugment leve")
    ap.add_argument("--recipe", type=Path, help="YAML com feature_root e features (substitui a lista)")
    ap.add_argument("--init-from", help="run cujo checkpoint inicia este (ajuste fino)")
    a = ap.parse_args()

    run = DATA / "runs" / a.name
    run.mkdir(parents=True, exist_ok=True)
    sm = 1 if a.specaug else 0
    cfg = {
        "window_step_ms": 10,
        "train_dir": str(run / "model"),
        "features": [
            {"features_dir": str(FEAT / "pos"), "sampling_weight": 2.0, "penalty_weight": 1.0, "truth": True,
             "truncation_strategy": "truncate_start", "type": "mmap"},
            {"features_dir": str(FEAT / "adv"), "sampling_weight": a.adv_weight, "penalty_weight": 1.0, "truth": False,
             "truncation_strategy": "truncate_start", "type": "mmap"},
            {"features_dir": str(FEAT / "speech"), "sampling_weight": 10.0, "penalty_weight": 1.0, "truth": False,
             "truncation_strategy": "random", "type": "mmap"},
            {"features_dir": str(FEAT / "background"), "sampling_weight": 5.0, "penalty_weight": 1.0, "truth": False,
             "truncation_strategy": "random", "type": "mmap"},
        ],
        "training_steps": [a.steps],
        "positive_class_weight": [1],
        "negative_class_weight": [a.neg_weight],
        "learning_rates": [a.lr],
        "batch_size": 128,
        "time_mask_max_size": [5 * sm],
        "time_mask_count": [2 * sm],
        "freq_mask_max_size": [3 * sm],
        "freq_mask_count": [2 * sm],
        "eval_step_interval": 500,
        "clip_duration_ms": 1500,
        "target_minimization": a.target_faph,
        "minimization_metric": "ambient_false_positives_per_hour",
        "maximization_metric": "average_viable_recall",
    }
    if a.recipe:
        rec = yaml.safe_load(a.recipe.read_text())
        root = DATA / rec.get("feature_root", "features")
        cfg["features"] = [dict(f, features_dir=str(root / f.pop("set")), type="mmap") for f in rec["features"]]
        for k in ("negative_class_weight", "positive_class_weight", "learning_rates", "training_steps"):
            if k in rec:
                cfg[k] = rec[k]
    if a.init_from:
        src = DATA / "runs" / a.init_from / "model" / "restore"
        dst = run / "model" / "restore"
        if not dst.exists():
            shutil.copytree(src, dst)
    yml = run / "training_parameters.yaml"
    yml.write_text(yaml.dump(cfg))
    cmd = [
        sys.executable, "-m", "microwakeword.model_train_eval",
        f"--training_config={yml}", f"--train={a.train}", "--restore_checkpoint=1",
        "--test_tf_nonstreaming=0", "--test_tflite_nonstreaming=0", "--test_tflite_nonstreaming_quantized=0",
        "--test_tflite_streaming=1", "--test_tflite_streaming_quantized=1", "--use_weights=best_weights",
        "mixednet", "--pointwise_filters=64,64,64,64", "--repeat_in_block=1,1,1,1",
        "--mixconv_kernel_sizes=[5],[7,11],[9,15],[23]", "--residual_connection=0,0,0,0",
        "--first_conv_filters=32", "--first_conv_kernel_size=5", "--stride=3",
    ]
    print(" ".join(cmd), flush=True)
    sys.exit(subprocess.call(cmd))


if __name__ == "__main__":
    main()
