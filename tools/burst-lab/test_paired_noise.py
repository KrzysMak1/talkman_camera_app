#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
import array
import importlib.util
import math
from pathlib import Path
import random
import subprocess
import sys
import tempfile
import unittest
import json

MODULE = Path(__file__).with_name('paired_noise.py')
spec = importlib.util.spec_from_file_location('paired_noise', MODULE)
noise = importlib.util.module_from_spec(spec)
spec.loader.exec_module(noise)


def paired_flats():
    # Calibrated synthetic Bayer flat tiles, independent Gaussian read/shot
    # samples. Independent RNG reference; no Android/handset or sensor data.
    rng = random.Random(19950)
    width, height = 256, 256
    black = (64, 65, 66, 67)
    slopes = (0.07, 0.11, 0.15, 0.19)
    offsets = (2.0, 3.0, 4.0, 5.0)
    a, b = array.array('H'), array.array('H')
    for y in range(height):
        for x in range(width):
            c = 2 * (y & 1) + (x & 1)
            signal = 64 + 48 * (x // 16)
            sigma = math.sqrt(slopes[c] * signal + offsets[c])
            a.append(round(black[c] + signal + rng.gauss(0, sigma)))
            b.append(round(black[c] + signal + rng.gauss(0, sigma)))
    return width, height, black, slopes, offsets, a, b


class PairedNoiseTests(unittest.TestCase):
    def test_exact_difference_variance(self):
        # Four samples in one band; centered differences -4,-2,2,4.
        acc = noise.BandStats()
        for delta in (-4, -2, 2, 4):
            acc.add(100.0, delta)
        self.assertAlmostEqual(acc.mean_signal, 100)
        self.assertAlmostEqual(acc.mean_delta, 0)
        self.assertAlmostEqual(acc.variance(), 40.0 / 6.0)

    def test_known_fit_and_nonnegative_boundary(self):
        def bands(signal, variance):
            return [{'samples':100,'mean_signal':x,'variance':y,'mean_delta':0}
                    for x,y in zip(signal,variance)]
        measured = noise.fit_nonnegative(bands([50,150,250],[5,15,25]))
        self.assertAlmostEqual(measured['slope'], 0.1)
        self.assertAlmostEqual(measured['intercept'], 0.0)
        self.assertAlmostEqual(measured['weighted_rmse'], 0.0)
        measured = noise.fit_nonnegative(bands([50,150,250],[20,10,5]))
        self.assertAlmostEqual(measured['slope'], 0.0)
        self.assertAlmostEqual(measured['intercept'], 35/3)

    def test_synthetic_distinct_cfa_models(self):
        w,h,black,slopes,offsets,a,b = paired_flats()
        results = noise.analyse_pair(a,b,w,h,'RGGB',black,1023,16,128)
        self.assertEqual([x['phase'] for x in results], ['R','G1','G2','B'])
        for i,phase in enumerate(results):
            self.assertEqual(phase['usable_pairs'], w*h//4)
            self.assertGreaterEqual(phase['fit']['bands'], 8)
            self.assertAlmostEqual(phase['fit']['slope'], slopes[i], delta=0.025)
            self.assertAlmostEqual(phase['fit']['intercept'], offsets[i], delta=6.0)
            self.assertLess(abs(phase['fit']['max_band_mean_delta']), 3)

    def test_one_signal_band_does_not_claim_model(self):
        w,h=32,32
        a=array.array('H',[200]*(w*h)); b=array.array('H',[202]*(w*h))
        results=noise.analyse_pair(a,b,w,h,'BGGR',(64,64,64,64),1023,16,8)
        self.assertEqual([p['phase'] for p in results],['B','G1','G2','R'])
        for p in results:
            self.assertIsNone(p['fit'])
            self.assertEqual(p['usable_pairs'],256)
            self.assertAlmostEqual(p['bands'][0]['mean_delta'], -2)
            self.assertAlmostEqual(p['bands'][0]['variance'], 0)

    def test_saturated_pairs_not_used(self):
        w,h=32,32
        a=array.array('H',[500]*(w*h));b=array.array('H',[500]*(w*h))
        for y in range(0,h,2):
            for x in range(0,w//2,2):
                b[y*w+x]=1023
        results=noise.analyse_pair(a,b,w,h,'RGGB',(64,64,64,64),1023,16,8)
        self.assertEqual(results[0]['usable_pairs'],128)
        self.assertEqual(results[0]['clipped_pairs'],128)
        self.assertEqual(results[1]['usable_pairs'],256)

    def flat(self,signal,sigma,w=256,h=256,black=64,white=1023):
        rng=random.Random(7)
        one=lambda: array.array('H',(min(white,max(0,round(black+signal+rng.gauss(0,sigma)))) for _ in range(w*h)))
        return noise.analyse_pair(one(),one(),w,h,'RGGB',(black,)*4,white,16,128)

    def test_samples_below_black_keep_dark_variance(self):
        for p in self.flat(3,4):
            self.assertEqual(p['clipped_pairs'],0)
            self.assertAlmostEqual(p['bands'][0]['variance'],16,delta=1)
            self.assertAlmostEqual(p['bands'][0]['mean_signal'],3,delta=0.2)

    def test_partly_clipped_band_is_left_out(self):
        for p in self.flat(950,10):
            self.assertGreater(p['clipped_pairs'],0)
            self.assertEqual(p['clipped_bands'],[15])
            self.assertEqual(p['bands'],[])

    def test_cli_same_data_no_file_writes(self):
        w,h,black,_,_,a,b=paired_flats()
        with tempfile.TemporaryDirectory() as d:
            d=Path(d); paths=[d/'first.raw16',d/'second.raw16']
            for p,data in zip(paths,(a,b)):
                c=array.array('H',data)
                if sys.byteorder!='little':c.byteswap()
                p.write_bytes(c.tobytes())
            before={p.name:p.read_bytes() for p in paths}
            p=subprocess.run([sys.executable,str(MODULE),str(paths[0]),str(paths[1]),'--width',str(w),'--height',str(h),'--bayer','RGGB','--black-levels',*(str(x) for x in black),'--white-level','1023','--iso','100','--exposure-ns','10000000'],capture_output=True,text=True,check=True)
            data=json.loads(p.stdout)
            self.assertEqual(data['iso'],100)
            self.assertEqual(data['exposure_ns'],10000000)
            self.assertEqual(data['scope'],'paired_flat_calibration_only')
            self.assertEqual(data['exposure_metadata'],'caller_attested_not_embedded_in_raw16')
            self.assertEqual(len(data['phases']),4)
            self.assertEqual(before,{p.name:p.read_bytes() for p in paths})
            self.assertEqual(set(before),{p.name for p in d.iterdir()})

if __name__=='__main__':unittest.main()
