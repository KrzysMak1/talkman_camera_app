#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Read-only, explicit-ROI JPEG A/B measurements; no registration or winner."""
import sys

# The documented normal CLI must not create bytecode files while importing
# dependencies or the in-repository helper (nor write image/report files).
sys.dont_write_bytecode = True

import argparse
import json
import math
from pathlib import Path

import numpy as np
from PIL import Image

# Reuse the repository's existing ordinary JPEG limits, full-frame clipping
# and global edge/luma metrics. Do not copy or change that tool.
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "burst-reference"))
from reference import _measure

MAX_ROIS = 16
MAX_ROI_PIXELS = 1_000_000
MAX_SPEC_BYTES = 64 * 1024
ROLES = {"flat", "edge", "highlight", "color"}

def _rect(value):
    if (not isinstance(value, list) or len(value) != 4 or
            any(type(n) is not int for n in value)):
        raise ValueError("ROI rectangle must be [x,y,width,height] integers")
    x, y, w, h = value
    if x < 0 or y < 0 or min(w,h) < 8 or w*h > MAX_ROI_PIXELS:
        raise ValueError("ROI outside size limits")
    return x,y,w,h

def _validate_rois(spec):
    if not isinstance(spec,list) or not 1 <= len(spec) <= MAX_ROIS:
        raise ValueError("provide 1–16 explicit ROI pairs")
    validated=[]
    for item in spec:
        if not isinstance(item,dict) or set(item) != {"role","a","b"}:
            raise ValueError("ROI object requires role, a and b")
        if not isinstance(item["role"],str) or item["role"] not in ROLES:
            raise ValueError("ROI role must be flat, edge, highlight or color")
        a,b=_rect(item["a"]),_rect(item["b"])
        if a[2:] != b[2:]:
            raise ValueError("paired ROI sizes must be identical")
        validated.append((item["role"],a,b))
    return validated

def _number(value, integral=False):
    try:
        # EXIF numeric values may be IFDRational; do not accept text.
        if isinstance(value, (str, bytes, bool, list, tuple, dict)):
            return None
        number=float(value)
    except (ValueError,TypeError,OverflowError,ZeroDivisionError):
        return None
    if not math.isfinite(number) or number <= 0:
        return None
    if integral:
        return int(number) if number.is_integer() else None
    return number

def _metadata(image):
    try:
        exif=image.getexif()
        nested=exif.get_ifd(34665) if 34665 in exif else {}
    except (OSError,ValueError,TypeError,KeyError,AttributeError):
        return {"iso":None,"exposure_seconds":None,"f_number":None,"focal_length_mm":None}
    result={}
    for name,tag,integer in (("iso",34855,True),("exposure_seconds",33434,False),
                             ("f_number",33437,False),("focal_length_mm",37386,False)):
        values=[_number(block.get(tag),integer) for block in (exif,nested) if tag in block]
        result[name]=values[0] if values and values[0] is not None and all(v==values[0] for v in values) else None
    return result

def _roi_metrics(image, rect, role):
    x,y,w,h=rect
    if x+w > image.width or y+h > image.height:
        raise ValueError("ROI extends beyond JPEG dimensions")
    rgb=np.asarray(image.crop((x,y,x+w,y+h)).convert("RGB"),dtype=np.float64)
    luma=0.299*rgb[...,0]+0.587*rgb[...,1]+0.114*rgb[...,2]
    r_minus=rgb[...,0]-luma
    b_minus=rgb[...,2]-luma
    out={"luma_mean":float(luma.mean()),
         "near_clip_fraction":float(np.any(rgb>=250,axis=2).mean()),
         "near_black_fraction":float(np.all(rgb<=5,axis=2).mean())}
    if role=="flat":
        out.update(luma_std=float(luma.std()),
                   chroma_spread=float(np.hypot(r_minus.std(),b_minus.std())),
                   luma_adjacent_rms=float(np.sqrt((np.mean(np.diff(luma,axis=0)**2)+
                                                    np.mean(np.diff(luma,axis=1)**2))/2)))
    elif role=="edge":
        dx=luma[1:-1,2:]-luma[1:-1,:-2]
        dy=luma[2:,1:-1]-luma[:-2,1:-1]
        magnitude=np.hypot(dx,dy)/2
        out.update(edge_mean=float(magnitude.mean()),
                   edge_rms=float(np.sqrt(np.mean(magnitude**2))),
                   edge_p95=float(np.percentile(magnitude,95)))
    elif role=="color":
        out.update(mean_r_minus_luma=float(r_minus.mean()),mean_b_minus_luma=float(b_minus.mean()),
                   chroma_spread=float(np.hypot(r_minus.std(),b_minus.std())))
    return out

def _read_side(path,rois,side):
    geometry,_,frame=_measure(path)
    with Image.open(path) as image:
        # Reference helper already qualified the decoded ordinary JPEG.
        if image.format!="JPEG" or image.size!=geometry[:2] or image.getexif().get(274,1)!=geometry[2]:
            raise ValueError("JPEG geometry changed during read")
        metadata=_metadata(image)
        metrics=[_roi_metrics(image,entry[side],entry[0]) for entry in rois]
    return geometry,frame,metadata,metrics

def compare(a,b,spec):
    rois=_validate_rois(spec)
    ga,fa,ma,ra=_read_side(a,rois,1)
    gb,fb,mb,rb=_read_side(b,rois,2)
    if ga[2]!=gb[2]:
        raise ValueError("JPEG orientations differ; provide matching stored orientations")
    return {"alignment":"explicit_rois_only",
            "geometry":{"a":list(ga),"b":list(gb)},
            "whole_frame_same_geometry":ga[:2]==gb[:2],
            "whole_frame":{"a":fa,"b":fb},
            "metadata":{"a":ma,"b":mb},
            "rois":[{"role":entry[0],"a":ra[i],"b":rb[i]} for i,entry in enumerate(rois)]}

class _SafeParser(argparse.ArgumentParser):
    def error(self, message):
        # argparse's default diagnostics may echo unrecognized argument values.
        safe = ("could not read local JPEG or ROI specification",
                "invalid JPEG, ROI specification, or image geometry")
        super().error(message if message in safe else "invalid command arguments")

def main(argv=None):
    parser=_SafeParser(prog="nr-ab",description=__doc__)
    parser.add_argument("a",help="baseline JPEG")
    parser.add_argument("b",help="candidate JPEG")
    parser.add_argument("--rois",required=True,help="local JSON file of paired explicit pixel rectangles")
    args=parser.parse_args(argv)
    try:
        path=Path(args.rois)
        if path.stat().st_size>MAX_SPEC_BYTES:
            raise ValueError("ROI specification exceeds limit")
        spec=json.loads(path.read_text(encoding="utf-8"))
        report=compare(args.a,args.b,spec)
    except OSError:
        parser.error("could not read local JPEG or ROI specification")
    except (ValueError,TypeError):
        parser.error("invalid JPEG, ROI specification, or image geometry")
    print(json.dumps(report,indent=2,allow_nan=False))
    return 0

if __name__=="__main__":
    raise SystemExit(main())
