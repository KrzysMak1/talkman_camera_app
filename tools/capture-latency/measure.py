#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Compute named app-stage intervals from manually transcribed isolated timing marks."""
import argparse
import json

STAGES = ("press", "request", "jpeg_native", "shutter_ready", "scoped_publish_update_return")

def intervals(press, request, jpeg_native, shutter_ready, scoped_publish_update_return):
    # The two completion observations have no required ordering relative to each other.
    if not (press <= request <= jpeg_native <= shutter_ready and
            jpeg_native <= scoped_publish_update_return):
        raise ValueError("inconsistent ordinary one-shot stage order")
    return {
        "press_to_request_mark_us": request - press,
        "request_mark_to_jpeg_callback_us": jpeg_native - request,
        "press_to_app_shutter_ready_us": shutter_ready - press,
        "press_to_scoped_publish_update_return_us": scoped_publish_update_return - press,
        "jpeg_callback_to_scoped_publish_update_return_us": scoped_publish_update_return - jpeg_native,
    }

def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--isolated-one-shot", action="store_true", required=True,
                        help="owner confirms exactly one matching ordinary capture; no overlap")
    for stage in STAGES:
        parser.add_argument("--" + stage.replace("_", "-") + "-us", type=int, required=True)
    args = parser.parse_args(argv)
    try:
        result = intervals(*(getattr(args, stage+"_us") for stage in STAGES))
    except ValueError as exc:
        parser.error(str(exc))
    print(json.dumps(result, indent=2))
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
