from __future__ import annotations

import argparse
import json
import os
import sys
import tempfile
from collections.abc import Sequence
from dataclasses import asdict
from pathlib import Path

from sportspilot_research.edge_benchmark import evaluate_edge_benchmark, evaluate_edge_segments
from sportspilot_research.edge_dataset import load_edge_dataset


def build_report(
    input_path: str | Path,
    *,
    bootstrap_iterations: int = 2_000,
    confidence: float = 0.95,
    seed: int = 29,
    minimum_segment_size: int = 30,
) -> dict[str, object]:
    observations, labels = load_edge_dataset(input_path)
    aggregate = evaluate_edge_benchmark(
        observations,
        bootstrap_iterations=bootstrap_iterations,
        confidence=confidence,
        seed=seed,
    )
    segments = evaluate_edge_segments(
        observations,
        labels,
        minimum_segment_size=minimum_segment_size,
    )
    return {
        "schema_version": 1,
        "input": Path(input_path).name,
        "methodology": {
            "market_reference": "multi-source contemporaneous no-vig probabilities",
            "scores": ["multiclass_brier", "multiclass_log_loss"],
            "uncertainty": "paired event-cluster bootstrap",
            "bootstrap_iterations": bootstrap_iterations,
            "confidence": confidence,
            "seed": seed,
            "minimum_segment_size": minimum_segment_size,
            "validation_boundary": (
                "Temporal metadata and freshness are checked; upstream feature leakage, "
                "source independence and data provenance require separate audit."
            ),
        },
        "aggregate": asdict(aggregate),
        "segments": [asdict(item) for item in segments],
    }


def _atomic_write(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary_path: str | None = None
    try:
        with tempfile.NamedTemporaryFile(
            mode="w",
            encoding="utf-8",
            dir=path.parent,
            prefix=f".{path.name}.",
            suffix=".tmp",
            delete=False,
        ) as target:
            temporary_path = target.name
            target.write(content)
            target.flush()
            os.fsync(target.fileno())
        os.replace(temporary_path, path)
    finally:
        if temporary_path is not None and os.path.exists(temporary_path):
            os.unlink(temporary_path)


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Build a reproducible 1X2 model-versus-market JSON report from JSONL."
    )
    parser.add_argument("--input", required=True, help="Path to normalized event JSONL")
    parser.add_argument("--output", default="-", help="Output JSON path (default: stdout)")
    parser.add_argument("--bootstrap-iterations", type=int, default=2_000)
    parser.add_argument("--confidence", type=float, default=0.95)
    parser.add_argument("--seed", type=int, default=29)
    parser.add_argument("--minimum-segment-size", type=int, default=30)
    args = parser.parse_args(argv)
    try:
        report = build_report(
            args.input,
            bootstrap_iterations=args.bootstrap_iterations,
            confidence=args.confidence,
            seed=args.seed,
            minimum_segment_size=args.minimum_segment_size,
        )
        output = json.dumps(report, allow_nan=False, sort_keys=True, indent=2) + "\n"
        if args.output == "-":
            sys.stdout.write(output)
        else:
            _atomic_write(Path(args.output), output)
    except (OSError, ValueError) as exc:
        parser.exit(2, f"edge-report: {exc}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
