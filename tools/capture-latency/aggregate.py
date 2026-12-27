#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Compare owner-transcribed isolated one-shot app timing observations."""
import argparse
import json
import sys

# Keep the owner-local arithmetic helper free of generated module cache files.
sys.dont_write_bytecode = True
from measure import intervals

ENDPOINTS = ("app_shutter_ready_us", "scoped_publish_update_return_us")
P95_MIN_INCLUDED = 20

def nearest_rank(values, percentile):
    if not values:
        return None
    ordered = sorted(values)
    rank = (percentile*len(ordered)+99)//100
    return ordered[rank-1]

def summarize(shots, inconclusive):
    if inconclusive < 0:
        raise ValueError("inconclusive count must be nonnegative")
    if len(shots)+inconclusive == 0:
        raise ValueError("each condition requires at least one owner-reported attempt")
    durations = [intervals(*shot) for shot in shots]
    endpoints = {}
    for endpoint in ENDPOINTS:
        values = [d["press_to_"+endpoint] for d in durations]
        endpoints[endpoint] = {
            "p50": nearest_rank(values,50),
            "p95": nearest_rank(values,95) if len(values)>=P95_MIN_INCLUDED else None,
        }
    return {
        "counts": {"included":len(shots), "inconclusive":inconclusive,
                   "attempted":len(shots)+inconclusive},
        "endpoints": endpoints,
    }

def compare(control_shots, candidate_shots, control_inconclusive, candidate_inconclusive):
    control = summarize(control_shots,control_inconclusive)
    candidate = summarize(candidate_shots,candidate_inconclusive)
    differences = {}
    for endpoint in ENDPOINTS:
        differences[endpoint] = {}
        for percentile in ("p50","p95"):
            a = control["endpoints"][endpoint][percentile]
            b = candidate["endpoints"][endpoint][percentile]
            differences[endpoint][percentile] = None if a is None or b is None else b-a
    return {
        "percentile_method":"nearest rank (ceil(p*n)); descriptive unpaired summaries",
        "p95_min_included_per_condition":P95_MIN_INCLUDED,
        "control":control,
        "candidate":candidate,
        "candidate_minus_control_us":differences,
        "scope":"owner-confirmed isolated app stages; not displayed-preview or durable-file timing",
    }

def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--confirm-owner-isolation", action="store_true", required=True,
                        help="owner independently confirms each isolated matched ordinary session")
    for group in ("control","candidate"):
        parser.add_argument("--"+group+"-shot", action="append", nargs=5, type=int, default=[],
                            metavar=("PRESS","REQUEST","JPEG","READY","PUBLISH"),
                            help="one independently isolated five-mark set in microseconds")
        parser.add_argument("--"+group+"-inconclusive", required=True, type=int,
                            help="number of owner-reported attempts not qualifying for entry")
    args=parser.parse_args(argv)
    try:
        result=compare(args.control_shot,args.candidate_shot,
                       args.control_inconclusive,args.candidate_inconclusive)
    except ValueError as exc:
        parser.error(str(exc))
    print(json.dumps(result,indent=2))
    return 0

if __name__=="__main__":
    raise SystemExit(main())
