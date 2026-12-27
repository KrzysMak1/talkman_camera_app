#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Read-only paired-flat Bayer noise calibration, offline, ordinary RAW16.

Idea/reference: Lorenzo Giannoccaro's GPL-3.0-or-later Arco cityman-camera
uses differences of aligned RAW pairs for noise estimation. This independent
calibration utility uses static uniform flat-field pairs, separate Bayer
phases, centered difference variance and nonnegative least-squares fitting.
No Arco source, sensor calibration data, or on-device processing is copied.
"""
import argparse
import array
import json
import os
from pathlib import Path
import sys


class BandStats:
    """Constant-memory centered difference moments in sensor-code units."""
    def __init__(self):
        self.count = 0
        self.mean_signal = 0.0
        self.mean_delta = 0.0
        self.delta_m2 = 0.0

    def add(self, signal, delta):
        self.count += 1
        self.mean_signal += (signal - self.mean_signal) / self.count
        old = delta - self.mean_delta
        self.mean_delta += old / self.count
        self.delta_m2 += old * (delta - self.mean_delta)

    def variance(self):
        # Two independent, equal-exposure samples: var(A-B)=2*var(A).
        if self.count < 2:
            return None
        return max(0.0, self.delta_m2 / (2 * (self.count - 1)))


def phase_labels(bayer):
    if bayer not in ('RGGB', 'BGGR', 'GRBG', 'GBRG'):
        raise ValueError('unsupported explicit Bayer order')
    seen_green = 0
    labels = []
    for c in bayer:
        if c == 'G':
            seen_green += 1
            labels.append(f'G{seen_green}')
        else:
            labels.append(c)
    return labels


def fit_nonnegative(bands):
    """Weighted fit variance=a*signal+b, a,b>=0; no sensor model if sparse."""
    if len(bands) < 3:
        return None
    n = sum(b['samples'] for b in bands)
    xm = sum(b['samples'] * b['mean_signal'] for b in bands) / n
    ym = sum(b['samples'] * b['variance'] for b in bands) / n
    xx = sum(b['samples'] * (b['mean_signal']-xm)**2 for b in bands)
    xy = sum(b['samples'] * (b['mean_signal']-xm)*(b['variance']-ym) for b in bands)
    yy = sum(b['samples'] * (b['variance']-ym)**2 for b in bands)
    if xx <= 0:
        return None
    slope = xy / xx
    intercept = ym - slope*xm
    # For this convex two-dimensional problem the optimum is the unconstrained
    # fit (if feasible), or lies on one of the two axes. Compare both axes.
    candidates = [(0.0, max(0.0,ym)), (max(0.0, sum(b['samples']*b['mean_signal']*b['variance'] for b in bands) /
                      sum(b['samples']*b['mean_signal']**2 for b in bands)), 0.0)]
    if slope >= 0 and intercept >= 0:
        candidates.append((slope,intercept))
    def error(ab):
        a,b = ab
        return sum(p['samples']*(p['variance']-(a*p['mean_signal']+b))**2 for p in bands)
    best = min(candidates,key=error)
    residual = error(best)
    return {'slope':best[0], 'intercept':best[1], 'bands':len(bands),
            'samples':n, 'weighted_rmse':(residual/n)**0.5,
            'weighted_r2':None if yy==0 else 1-residual/yy,
            'max_band_mean_delta':max(abs(b['mean_delta']) for b in bands),
            'signal_min':min(b['mean_signal'] for b in bands),
            'signal_max':max(b['mean_signal'] for b in bands)}


# A band losing more pairs than this to clipping has a biased variance.
MAX_CLIPPED_FRACTION=0.001


def analyse_pair(a,b,width,height,bayer,black_levels,white_level,bins=16,min_samples=128):
    if width<=0 or height<=0 or width%2 or height%2 or len(a)!=width*height or len(b)!=width*height:
        raise ValueError('RAW16 pair must have equal, positive even Bayer dimensions')
    labels=phase_labels(bayer)
    if len(black_levels)!=4 or not 1<=white_level<=65535 or any(not 0<=black<white_level for black in black_levels):
        raise ValueError('explicit black levels and white level are inconsistent')
    if not 3<=bins<=128 or min_samples<2:
        raise ValueError('expected 3..128 bands and at least 2 samples per band')
    levels=[white_level-x for x in black_levels]
    bands=[[BandStats() for _ in range(bins)] for _ in labels]
    clipped=[0]*4
    band_clipped=[[0]*bins for _ in labels]
    usable=[0]*4
    for y in range(height):
        row_phase=(y&1)*2
        for x in range(width):
            phase=row_phase+(x&1)
            pos=y*width+x
            av,bv=a[pos],b[pos]
            signal=(av+bv)*0.5-black_levels[phase]
            band=max(0,min(bins-1,int(signal*bins/levels[phase])))
            # Noise takes dark samples below the black level: only code 0 and
            # the white level are real clip limits. Censored pairs are counted
            # for their band, so that a partly clipped band can be left out.
            if av<=0 or bv<=0 or av>=white_level or bv>=white_level:
                clipped[phase]+=1
                band_clipped[phase][band]+=1
                continue
            bands[phase][band].add(signal,av-bv)
            usable[phase]+=1
    result=[]
    for c,label in enumerate(labels):
        report=[]
        clipped_bands=[]
        for i,stats in enumerate(bands[c]):
            if stats.count<min_samples:
                continue
            if band_clipped[c][i]>MAX_CLIPPED_FRACTION*(stats.count+band_clipped[c][i]):
                clipped_bands.append(i)
                continue
            report.append({'bin':i,'samples':stats.count,'mean_signal':stats.mean_signal,
                           'mean_delta':stats.mean_delta,'variance':stats.variance()})
        result.append({'phase':label,'black_level':black_levels[c],
                       'usable_pairs':usable[c],'clipped_pairs':clipped[c],
                       'clipped_bands':clipped_bands,
                       'unfitted_pairs':usable[c]-sum(p['samples'] for p in report),
                       'bands':report,'fit':fit_nonnegative(report)})
    return result


def read_raw16(path,width,height):
    if width<=0 or height<=0:
        raise ValueError('expected positive dimensions')
    n=width*height
    with Path(path).open('rb') as f:
        data=array.array('H')
        if data.itemsize!=2:
            raise ValueError('host unsigned short must be 16 bits')
        # Size validation happens before allocating the input plane.
        if os.fstat(f.fileno()).st_size != n*2:
            raise ValueError('RAW16 file length does not match explicit dimensions')
        data.fromfile(f,n)
        if f.read(1):
            raise ValueError('unexpected trailing bytes in RAW16')
    if sys.byteorder!='little':
        data.byteswap()
    return data


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('first',type=Path);p.add_argument('second',type=Path)
    p.add_argument('--width',type=int,required=True);p.add_argument('--height',type=int,required=True)
    p.add_argument('--bayer',choices=('RGGB','BGGR','GRBG','GBRG'),required=True)
    p.add_argument('--black-levels',type=int,nargs=4,required=True,metavar='CODE')
    p.add_argument('--white-level',type=int,required=True)
    p.add_argument('--iso',type=int,required=True,help='same verified ISO of both captures')
    p.add_argument('--exposure-ns',type=int,required=True,help='same verified exposure of both captures')
    p.add_argument('--bins',type=int,default=16);p.add_argument('--min-samples',type=int,default=128)
    a=p.parse_args()
    try:
        if a.first.samefile(a.second):
            raise ValueError('provide distinct independent captures')
        if a.iso<=0 or a.exposure_ns<=0:
            raise ValueError('expected positive matching exposure metadata')
        first=read_raw16(a.first,a.width,a.height)
        second=read_raw16(a.second,a.width,a.height)
        result=analyse_pair(first,second,a.width,a.height,a.bayer,a.black_levels,a.white_level,a.bins,a.min_samples)
        print(json.dumps({'scope':'paired_flat_calibration_only','units':'sensor_codes','width':a.width,'height':a.height,
                          'bayer':a.bayer,'white_level':a.white_level,'iso':a.iso,'exposure_ns':a.exposure_ns,
                          'exposure_metadata':'caller_attested_not_embedded_in_raw16',
                          'bins':a.bins,'min_samples':a.min_samples,'phases':result},indent=2,allow_nan=False))
    except (ValueError,OSError,EOFError) as e:
        p.exit(2,str(e)+'\n')

if __name__=='__main__':main()
