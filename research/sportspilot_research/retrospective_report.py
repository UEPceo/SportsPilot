"""Run the explicitly non-point-in-time OpenFootball retrospective diagnostic."""

from __future__ import annotations

import argparse
import json
from datetime import datetime
from pathlib import Path
from typing import Any

from .challenger_evaluation import (
    compare_poisson_challengers_retrospective,
    comparison_to_dict,
)
from .football_data import MatchResult


def _parse_timestamp(value: str | None, *, required: bool = False) -> datetime | None:
    if value is None:
        if required:
            raise ValueError("archive kickoff timestamp is required")
        return None
    parsed = datetime.fromisoformat(value)
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise ValueError("archive timestamps must include a timezone")
    return parsed


def load_archive(path: Path) -> list[MatchResult]:
    matches: list[MatchResult] = []
    with path.open(encoding="utf-8") as source:
        for line_number, line in enumerate(source, start=1):
            if not line.strip():
                continue
            try:
                row: dict[str, Any] = json.loads(line)
                matches.append(
                    MatchResult(
                        match_id=int(row["match_id"]),
                        utc_date=_parse_timestamp(row.get("utc_date"), required=True),
                        status=str(row["status"]),
                        matchday=row.get("matchday"),
                        home_team_id=row.get("home_team_id"),
                        home_team=str(row["home_team"]),
                        away_team_id=row.get("away_team_id"),
                        away_team=str(row["away_team"]),
                        home_goals=row.get("home_goals"),
                        away_goals=row.get("away_goals"),
                        last_updated=_parse_timestamp(row.get("last_updated")),
                        competition_code=str(row.get("competition_code", "PD")).upper(),
                    )
                )
            except (KeyError, TypeError, ValueError) as exc:
                raise ValueError(f"invalid archive row at line {line_number}") from exc
    if not matches:
        raise ValueError("archive contains no matches")
    return matches


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True, help="OpenFootball JSONL archive")
    parser.add_argument("--output", type=Path, required=True, help="JSON report destination")
    parser.add_argument("--embargo-hours", type=int, default=48)
    parser.add_argument("--minimum-holdout", type=int, default=100)
    parser.add_argument("--holdout-fraction", type=float, default=0.3)
    parser.add_argument("--bootstrap-iterations", type=int, default=2_000)
    args = parser.parse_args()

    matches = load_archive(args.input)
    report = compare_poisson_challengers_retrospective(
        matches,
        availability_embargo_hours=args.embargo_hours,
        minimum_holdout_sample=args.minimum_holdout,
        holdout_fraction=args.holdout_fraction,
        bootstrap_iterations=args.bootstrap_iterations,
        competition_code="PD",
    )
    payload = comparison_to_dict(report)
    payload["input_file"] = str(args.input)
    payload["input_match_count"] = len(matches)
    payload["report_type"] = "retrospective_assumed_availability_diagnostic"
    args.output.parent.mkdir(parents=True, exist_ok=True)
    temporary = args.output.with_suffix(args.output.suffix + ".tmp")
    temporary.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    temporary.replace(args.output)
    print(json.dumps({
        "output": str(args.output),
        "input_match_count": len(matches),
        "common_predictions": report.comparison.total_common_predictions,
        "holdout_sample_size": report.comparison.holdout_sample_size,
        "embargo_hours": report.availability_embargo_hours,
        "validation_status": report.comparison.validation_status,
        "model_approval": "not_granted",
    }, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
