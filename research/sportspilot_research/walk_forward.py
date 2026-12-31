from __future__ import annotations

from collections.abc import Sequence
import argparse
import json
import os
import sys
import tempfile
from pathlib import Path
from dataclasses import asdict, dataclass
from datetime import UTC, datetime
from typing import Any

import numpy as np

from .calibration import fit_multiclass_temperature_calibrator
from .football_data import MatchResult, _timestamp
from .poisson_baseline import predict_1x2_poisson_baseline


@dataclass(frozen=True)
class WalkForwardPrediction:
    match_id: int
    decision_at: datetime
    result_available_at: datetime
    home_team_id: int
    away_team_id: int
    probabilities: tuple[float, float, float]
    outcome: int
    training_matches: int


@dataclass(frozen=True)
class ProbabilityScore:
    sample_size: int
    multiclass_brier: float
    log_loss: float
    accuracy: float


@dataclass(frozen=True)
class CalibrationBin:
    lower: float
    upper: float
    sample_size: int
    mean_confidence: float
    empirical_accuracy: float


@dataclass(frozen=True)
class WalkForwardReport:
    model_id: str
    total_predictions: int
    calibration_sample_size: int
    test_sample_size: int
    calibration_cutoff: datetime
    temperature: float
    raw_test: ProbabilityScore
    calibrated_test: ProbabilityScore
    calibration_bins: tuple[CalibrationBin, ...]
    excluded_missing_availability: int
    excluded_insufficient_history: int
    validation_status: str


def _outcome(match: MatchResult) -> int:
    assert match.home_goals is not None and match.away_goals is not None
    if match.home_goals > match.away_goals:
        return 0
    return 1 if match.home_goals == match.away_goals else 2


def _score(probabilities: Sequence[Sequence[float]], outcomes: Sequence[int]) -> ProbabilityScore:
    p = np.asarray(probabilities, dtype=float)
    y = np.asarray(outcomes, dtype=int)
    if p.ndim != 2 or p.shape[1] != 3 or len(p) != len(y) or len(y) == 0:
        raise ValueError("score requires non-empty aligned 1X2 predictions and outcomes")
    if not np.isfinite(p).all() or not np.allclose(p.sum(axis=1), 1.0, atol=1e-6):
        raise ValueError("predictions must be finite normalized 1X2 probabilities")
    one_hot = np.eye(3)[y]
    return ProbabilityScore(
        sample_size=len(y),
        multiclass_brier=float(np.mean(np.sum((p - one_hot) ** 2, axis=1))),
        log_loss=float(-np.mean(np.log(np.clip(p[np.arange(len(y)), y], 1e-15, 1.0)))),
        accuracy=float(np.mean(np.argmax(p, axis=1) == y)),
    )


def _calibration_bins(
    probabilities: Sequence[Sequence[float]], outcomes: Sequence[int], bin_count: int
) -> tuple[CalibrationBin, ...]:
    p = np.asarray(probabilities, dtype=float)
    y = np.asarray(outcomes, dtype=int)
    confidence = p.max(axis=1)
    correct = (p.argmax(axis=1) == y).astype(float)
    edges = np.linspace(0.0, 1.0, bin_count + 1)
    result: list[CalibrationBin] = []
    for index in range(bin_count):
        upper_mask = (
            confidence <= edges[index + 1]
            if index == bin_count - 1
            else confidence < edges[index + 1]
        )
        mask = (confidence >= edges[index]) & upper_mask
        if mask.any():
            result.append(CalibrationBin(
                lower=float(edges[index]), upper=float(edges[index + 1]),
                sample_size=int(mask.sum()), mean_confidence=float(confidence[mask].mean()),
                empirical_accuracy=float(correct[mask].mean()),
            ))
        else:
            result.append(CalibrationBin(
                lower=float(edges[index]), upper=float(edges[index + 1]),
                sample_size=0, mean_confidence=0.0, empirical_accuracy=0.0,
            ))
    return tuple(result)


def build_walk_forward_predictions(
    matches: Sequence[MatchResult],
) -> tuple[tuple[WalkForwardPrediction, ...], int, int]:
    """Expanding-window forecasts; only pre-decision finished results with explicit
    provider lastUpdated <= decision time are allowed into each information set.
    """
    ordered = sorted(matches, key=lambda row: (row.utc_date, row.match_id))
    predictions: list[WalkForwardPrediction] = []
    missing_availability = 0
    insufficient_history = 0
    for target in ordered:
        if not target.finished:
            continue
        if None in (target.home_team_id, target.away_team_id):
            continue
        if target.last_updated is None:
            missing_availability += 1
            continue
        decision_at = target.utc_date
        if target.last_updated > decision_at:
            # The target's own result cannot be available at its pre-match decision.
            result_available_at = target.last_updated
        else:
            result_available_at = target.last_updated
        if result_available_at <= decision_at:
            missing_availability += 1
            continue
        history: list[MatchResult] = []
        for candidate in ordered:
            if candidate.match_id == target.match_id or not candidate.finished:
                continue
            if candidate.utc_date >= decision_at:
                continue
            if candidate.last_updated is None or candidate.last_updated > decision_at:
                continue
            history.append(candidate)
        try:
            prediction = predict_1x2_poisson_baseline(
                history, target.home_team_id, target.away_team_id, decision_at
            )
        except ValueError:
            insufficient_history += 1
            continue
        predictions.append(WalkForwardPrediction(
            match_id=target.match_id,
            decision_at=decision_at.astimezone(UTC),
            result_available_at=result_available_at.astimezone(UTC),
            home_team_id=target.home_team_id,
            away_team_id=target.away_team_id,
            probabilities=prediction.probabilities,
            outcome=_outcome(target),
            training_matches=prediction.training_matches,
        ))
    return tuple(predictions), missing_availability, insufficient_history


def evaluate_walk_forward(
    matches: Sequence[MatchResult],
    *,
    minimum_calibration_sample: int = 300,
    minimum_test_sample: int = 100,
    calibration_fraction: float = 0.4,
    calibration_bins: int = 10,
) -> WalkForwardReport:
    """Calibrate on an earlier chronological block and report only a later holdout.

    This report measures probability quality only. It does not infer betting edge,
    profitability, CLV or executable odds.
    """
    if minimum_calibration_sample < 50 or minimum_test_sample < 1:
        raise ValueError("minimum samples are below supported limits")
    if not 0.1 <= calibration_fraction <= 0.8:
        raise ValueError("calibration_fraction must be between 0.1 and 0.8")
    if calibration_bins < 2 or calibration_bins > 20:
        raise ValueError("calibration_bins must be between 2 and 20")

    rows, missing, insufficient = build_walk_forward_predictions(matches)
    if len(rows) < minimum_calibration_sample + minimum_test_sample:
        raise ValueError("insufficient walk-forward predictions for calibration and holdout")
    cut = int(len(rows) * (1.0 - calibration_fraction))
    cut = min(max(cut, minimum_calibration_sample), len(rows) - minimum_test_sample)
    calibration_rows, test_rows = rows[:cut], rows[cut:]
    from datetime import timedelta

    cutoff = test_rows[0].decision_at - timedelta(microseconds=1)
    usable_calibration = [row for row in calibration_rows if row.result_available_at <= cutoff]
    if len(usable_calibration) < minimum_calibration_sample:
        raise ValueError("insufficient calibration outcomes available before holdout cutoff")

    calibrator = fit_multiclass_temperature_calibrator(
        [row.probabilities for row in usable_calibration],
        [row.outcome for row in usable_calibration],
        [row.result_available_at for row in usable_calibration],
        trained_until=cutoff,
        minimum_sample_size=minimum_calibration_sample,
    )
    raw = [row.probabilities for row in test_rows]
    calibrated = [
        calibrator.predict(row.probabilities, row.decision_at) for row in test_rows
    ]
    # All holdout decisions must be strictly after the calibration cutoff.
    if any(row.decision_at <= calibrator.trained_until for row in test_rows):
        raise ValueError("holdout contains decisions at or before calibration cutoff")
    raw_score = _score(raw, [row.outcome for row in test_rows])
    calibrated_score = _score(calibrated, [row.outcome for row in test_rows])
    return WalkForwardReport(
        model_id="poisson_venue_baseline_v1+temperature_v1",
        total_predictions=len(rows),
        calibration_sample_size=len(usable_calibration),
        test_sample_size=len(test_rows),
        calibration_cutoff=cutoff,
        temperature=calibrator.temperature,
        raw_test=raw_score,
        calibrated_test=calibrated_score,
        calibration_bins=_calibration_bins(
            calibrated, [row.outcome for row in test_rows], calibration_bins
        ),
        excluded_missing_availability=missing,
        excluded_insufficient_history=insufficient,
        validation_status="probability_holdout_only_not_market_edge_or_profit_validation",
    )


def report_to_dict(report: WalkForwardReport) -> dict[str, Any]:
    """JSON-ready immutable report with explicit non-profitability status."""
    return asdict(report)


def load_match_jsonl(path: str | Path) -> tuple[MatchResult, ...]:
    """Load normalized provider records; last_updated is mandatory for leakage controls."""
    required = {
        "match_id", "utc_date", "status", "matchday", "home_team_id", "home_team",
        "away_team_id", "away_team", "home_goals", "away_goals", "last_updated",
    }
    rows: list[MatchResult] = []
    seen: set[int] = set()
    with Path(path).open("r", encoding="utf-8") as source:
        for line_number, raw in enumerate(source, 1):
            if not raw.strip():
                continue
            try:
                item = json.loads(raw)
                if not isinstance(item, dict) or set(item) != required:
                    raise ValueError("record fields do not match normalized match schema")
                match_id = item["match_id"]
                if isinstance(match_id, bool) or not isinstance(match_id, int) or match_id <= 0:
                    raise ValueError("match_id must be a positive integer")
                if match_id in seen:
                    raise ValueError(f"duplicate match_id: {match_id}")
                seen.add(match_id)
                def optional_int(key: str) -> int | None:
                    value = item[key]
                    if value is None:
                        return None
                    if isinstance(value, bool) or not isinstance(value, int):
                        raise ValueError(f"{key} must be an integer or null")
                    return value
                if not all(
                    isinstance(item[key], str)
                    for key in ("status", "home_team", "away_team")
                ):
                    raise ValueError("status and team names must be strings")
                rows.append(MatchResult(
                    match_id=match_id,
                    utc_date=_timestamp(item["utc_date"], "utc_date", required=True),
                    status=item["status"],
                    matchday=optional_int("matchday"),
                    home_team_id=optional_int("home_team_id"),
                    home_team=item["home_team"],
                    away_team_id=optional_int("away_team_id"),
                    away_team=item["away_team"],
                    home_goals=optional_int("home_goals"),
                    away_goals=optional_int("away_goals"),
                    last_updated=_timestamp(item["last_updated"], "last_updated"),
                ))
            except (json.JSONDecodeError, TypeError, ValueError) as exc:
                raise ValueError(f"{path}:{line_number}: {exc}") from exc
    if not rows:
        raise ValueError(f"{path}: dataset contains no match records")
    return tuple(rows)


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Run strict chronological Poisson calibration and holdout evaluation."
    )
    parser.add_argument("--input", required=True, help="Normalized football-data.org match JSONL")
    parser.add_argument("--output", default="-", help="JSON report path or stdout")
    parser.add_argument("--minimum-calibration-sample", type=int, default=300)
    parser.add_argument("--minimum-test-sample", type=int, default=100)
    parser.add_argument("--calibration-fraction", type=float, default=0.4)
    args = parser.parse_args(argv)
    try:
        report = evaluate_walk_forward(
            load_match_jsonl(args.input),
            minimum_calibration_sample=args.minimum_calibration_sample,
            minimum_test_sample=args.minimum_test_sample,
            calibration_fraction=args.calibration_fraction,
        )
        output = (
            json.dumps(report_to_dict(report), allow_nan=False, sort_keys=True, indent=2)
            + "\n"
        )
        if args.output == "-":
            sys.stdout.write(output)
        else:
            destination = Path(args.output)
            destination.parent.mkdir(parents=True, exist_ok=True)
            temporary: str | None = None
            try:
                with tempfile.NamedTemporaryFile(
                    mode="w", encoding="utf-8", dir=destination.parent,
                    prefix=f".{destination.name}.", suffix=".tmp", delete=False,
                ) as handle:
                    temporary = handle.name
                    handle.write(output)
                    handle.flush()
                    os.fsync(handle.fileno())
                os.replace(temporary, destination)
            finally:
                if temporary is not None and os.path.exists(temporary):
                    os.unlink(temporary)
    except (OSError, ValueError) as exc:
        parser.exit(2, f"walk-forward-report: {exc}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
