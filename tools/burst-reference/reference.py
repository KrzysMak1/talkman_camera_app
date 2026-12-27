#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Read-only, same-scene JPEG burst reference and near-clipping comparator."""
import argparse
import json
from pathlib import Path

import numpy as np
from PIL import Image, ImageFilter

MAX_FILE_BYTES = 32 * 1024 * 1024
MAX_PIXELS = 40_000_000
MAX_ANALYSIS_EDGE = 1024
GRID = 4

def _measure(path):
    if Path(path).stat().st_size > MAX_FILE_BYTES:
        raise ValueError("JPEG exceeds file size limit")
    with Image.open(path) as source:
        w, h = source.size
        if source.format != "JPEG" or source.mode not in ("RGB", "L"):
            raise ValueError("expected ordinary RGB or grayscale JPEG")
        if min(w, h) < 128 or w * h > MAX_PIXELS:
            raise ValueError("JPEG dimensions outside analysis limits")
        orientation = source.getexif().get(274, 1)
        if orientation not in range(1, 9):
            raise ValueError("unsupported orientation")
        # Full-resolution near clipping; do not infer RAW sensor clipping.
        clipped = count = luminance_sum = 0
        for row in range(0, h, 128):
            rgb = np.asarray(source.crop((0, row, w, min(h, row + 128))).convert("RGB"))
            clipped += int(np.count_nonzero(np.any(rgb >= 250, axis=2)))
            count += rgb.shape[0] * rgb.shape[1]
            luminance_sum += int(np.asarray(Image.fromarray(rgb).convert("L")).sum(dtype=np.uint64))
        scale = max(1.0, max(w, h) / MAX_ANALYSIS_EDGE)
        size = (max(1, round(w / scale)), max(1, round(h / scale)))
        if min(size) < 64:
            raise ValueError("analysis image is too narrow")
        # A small blur suppresses isolated pixel noise. This is a relative
        # edge proxy only, not a sharpness/MTF or alignment measurement.
        gray = source.resize(size, Image.Resampling.BOX).convert("L")
        gray = np.asarray(gray.filter(ImageFilter.GaussianBlur(0.65)), dtype=np.float64)
        scores = []
        for iy in range(GRID):
            for ix in range(GRID):
                tile = gray[iy*size[1]//GRID:(iy+1)*size[1]//GRID,
                            ix*size[0]//GRID:(ix+1)*size[0]//GRID]
                dx = tile[1:-1,2:] - tile[1:-1,:-2]
                dy = tile[2:,1:-1] - tile[:-2,1:-1]
                scores.append(float(np.mean(np.hypot(dx, dy))))
        return (w, h, orientation), np.asarray(scores), {
            "mean_luminance": luminance_sum / count,
            "near_clip_fraction": clipped / count,
            "median_edge_score": float(np.median(scores)),
        }

def compare(paths):
    """Compare two or three explicitly ordered JPEGs of the same static scene.

    No alignment, exposure matching, EXIF data publication, or saved output.
    Thresholds are deliberately conservative example values, not Lumia tuning.
    """
    if not 2 <= len(paths) <= 3:
        raise ValueError("provide two or three ordered JPEG files")
    geometry, base, first = _measure(paths[0])
    first.update(index=0, eligible=True, improved_tiles=0)
    frames = [first]
    best = 0
    for index, path in enumerate(paths[1:], 1):
        other_geometry, score, metrics = _measure(path)
        if other_geometry != geometry:
            raise ValueError("JPEG geometry or orientation differs")
        # Require a distributed improvement, not a single noisy/textured tile.
        improved = int(np.count_nonzero((score >= base * 1.15) & (score >= base + 1.0)))
        eligible = (abs(metrics["mean_luminance"] - first["mean_luminance"]) <= 8.0
                    and metrics["near_clip_fraction"] <= first["near_clip_fraction"] + 0.005
                    and improved >= 10
                    and metrics["median_edge_score"] >= first["median_edge_score"] + 1.0
                    and metrics["median_edge_score"] >= first["median_edge_score"] * 1.15)
        metrics.update(index=index, eligible=bool(eligible), improved_tiles=improved)
        frames.append(metrics)
        if eligible and metrics["median_edge_score"] > frames[best]["median_edge_score"]:
            best = index
    return {"suggested_index": best, "width": geometry[0], "height": geometry[1],
            "frames": frames}

def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jpeg", nargs="+", help="2–3 same-scene JPEGs, first is reference")
    args = parser.parse_args(argv)
    try:
        report = compare(args.jpeg)
    except (ValueError, OSError) as exc:
        parser.error(str(exc))
    print(json.dumps(report, indent=2))
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
