# SPDX-License-Identifier: GPL-3.0-or-later
import contextlib, hashlib, io, json, pathlib, shutil, subprocess, sys, tempfile, unittest
import numpy as np
from PIL import Image, ImageFilter, TiffImagePlugin
from compare import compare, main

class TestCompare(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root=pathlib.Path(self.tmp.name)
        yy,xx=np.indices((256,256))
        arr=np.full((256,256,3),120,dtype=np.uint8)
        arr[0:128,128:]=np.where(((xx[0:128,128:]//12)%2)[...,None],185,65)
        arr[128:,128:]=[170,70,30]
        self.arr=arr
        self.rois=[{"role":"flat","a":[10,10,100,100],"b":[10,10,100,100]},
                   {"role":"edge","a":[140,10,100,100],"b":[140,10,100,100]},
                   {"role":"highlight","a":[10,140,100,100],"b":[10,140,100,100]},
                   {"role":"color","a":[140,140,100,100],"b":[140,140,100,100]}]
    def save(self, img,name,metadata=False):
        path=self.root/(name+".jpg")
        kwargs={}
        if metadata:
            exif=Image.Exif()
            exif[274]=1
            exif[34855]=200
            exif[33434]=TiffImagePlugin.IFDRational(1,100)
            exif[33437]=TiffImagePlugin.IFDRational(2,1)
            exif[37386]=TiffImagePlugin.IFDRational(28,10)
            exif[315]='do not output private artist'
            kwargs['exif']=exif
        img.save(path,quality=95,subsampling=0,**kwargs)
        return path
    def test_blur_noise_clipping_and_metadata(self):
        img=Image.fromarray(self.arr)
        modified=np.asarray(img.filter(ImageFilter.GaussianBlur(2))).copy()
        rng=np.random.default_rng(42)
        patch=modified[0:128,0:128]
        patch[:]=np.clip(patch.astype(np.int16)+rng.integers(-15,16,patch.shape),0,255).astype(np.uint8)
        modified[128:,:128]=[255,180,180]
        a=self.save(img,'first',True);b=self.save(Image.fromarray(modified),'other')
        before=[hashlib.sha256(p.read_bytes()).hexdigest() for p in (a,b)]
        report=compare(a,b,self.rois)
        flat,edge,highlight,color=report['rois']
        self.assertGreater(flat['b']['luma_std'],flat['a']['luma_std'])
        self.assertGreater(flat['b']['chroma_spread'],flat['a']['chroma_spread'])
        self.assertGreater(edge['a']['edge_rms'],edge['b']['edge_rms'])
        self.assertGreater(edge['a']['edge_p95'],edge['b']['edge_p95'])
        self.assertGreater(highlight['b']['near_clip_fraction'],.9)
        self.assertGreater(color['a']['mean_r_minus_luma'],0)
        self.assertEqual(report['metadata']['a']['iso'],200)
        self.assertAlmostEqual(report['metadata']['a']['exposure_seconds'],.01)
        self.assertIsNone(report['metadata']['b']['iso'])
        self.assertNotIn('private artist',json.dumps(report))
        self.assertNotIn(str(a),json.dumps(report))
        self.assertEqual(before,[hashlib.sha256(p.read_bytes()).hexdigest() for p in (a,b)])
        spec=self.root/'regions.json';spec.write_text(json.dumps(self.rois))
        stdout=io.StringIO()
        with contextlib.redirect_stdout(stdout):
            self.assertEqual(main([str(a),str(b),'--rois',str(spec)]),0)
        self.assertEqual(json.loads(stdout.getvalue())['rois'][0]['role'],'flat')
    def test_explicit_offset(self):
        a=self.save(Image.fromarray(self.arr),'first')
        shifted=np.roll(self.arr,5,axis=1)
        b=self.save(Image.fromarray(shifted),'other')
        roi=[{"role":"edge","a":[145,10,90,90],"b":[150,10,90,90]}]
        report=compare(a,b,roi)
        self.assertAlmostEqual(report['rois'][0]['a']['edge_mean'],report['rois'][0]['b']['edge_mean'],delta=1.0)
        self.assertEqual(report['alignment'],'explicit_rois_only')
    def test_documented_cli_without_bytecode_writes(self):
        # A normal CLI process (no -B), with fresh isolated source copies.
        # Neither the source tree nor neutral input files may gain any bytes/files.
        tools=self.root/'tools'
        app=tools/'nr-ab'
        reference=tools/'burst-reference'
        app.mkdir(parents=True)
        reference.mkdir()
        source=pathlib.Path(__file__).resolve().parent
        shutil.copyfile(source/'compare.py',app/'compare.py')
        shutil.copyfile(source.parent/'burst-reference'/'reference.py',reference/'reference.py')
        a=self.save(Image.fromarray(self.arr),'first')
        b=self.save(Image.fromarray(self.arr),'other')
        spec=self.root/'regions.json';spec.write_text(json.dumps(self.rois))
        def snapshot():
            return {str(p.relative_to(self.root)):hashlib.sha256(p.read_bytes()).hexdigest()
                    for p in self.root.rglob('*') if p.is_file()}
        before=snapshot()
        result=subprocess.run([sys.executable,str(app/'compare.py'),str(a),str(b),'--rois',str(spec)],
                              capture_output=True,text=True,check=True)
        self.assertEqual(json.loads(result.stdout)['rois'][0]['role'],'flat')
        self.assertEqual(before,snapshot())
        self.assertFalse(any(self.root.rglob('__pycache__')))
        source_text=(app/'compare.py').read_text()
        self.assertLess(source_text.index('sys.dont_write_bytecode = True'),source_text.index('from reference import'))
        self.assertNotIn('parser.error(str(',source_text)
    def test_equal_flat(self):
        a=self.save(Image.fromarray(self.arr),'first')
        b=self.save(Image.fromarray(self.arr),'other')
        report=compare(a,b,self.rois)
        self.assertEqual(report['rois'][0]['a'],report['rois'][0]['b'])
        self.assertEqual(report['whole_frame']['a'],report['whole_frame']['b'])
    def test_geometry_guard(self):
        a=self.save(Image.fromarray(self.arr),'first')
        b=self.save(Image.fromarray(self.arr),'other')
        bad=[{"role":"flat","a":[0,0,50,50],"b":[0,0,49,50]}]
        with self.assertRaises(ValueError): compare(a,b,bad)
        with self.assertRaises(ValueError): compare(a,b,[])
    def test_nested_exif_and_conflicting_numeric_values(self):
        a=self.root/'nested.jpg'; b=self.root/'conflict.jpg'
        e=Image.Exif();e[34665]={34855:400,33434:TiffImagePlugin.IFDRational(1,50)}
        Image.fromarray(self.arr).save(a,exif=e)
        e[34855]=800
        Image.fromarray(self.arr).save(b,exif=e)
        result=compare(a,b,self.rois)
        self.assertEqual(result['metadata']['a']['iso'],400)
        self.assertAlmostEqual(result['metadata']['a']['exposure_seconds'],.02)
        self.assertIsNone(result['metadata']['b']['iso'])
    def test_full_talkman_crop(self):
        img=Image.new("RGB",(4992,3744),(110,110,110))
        a=self.save(img,'first'); b=self.save(img,'second')
        result=compare(a,b,[{"role":"flat","a":[2000,1500,100,100],"b":[2000,1500,100,100]}])
        self.assertEqual(result['geometry']['a'],[4992,3744,1])
        self.assertEqual(result['rois'][0]['a'],result['rois'][0]['b'])
        self.assertEqual(result['rois'][0]['a']['luma_std'],0.0)
    def test_orientation_guard(self):
        a=self.save(Image.fromarray(self.arr),'first')
        b=self.root/'other.jpg'
        e=Image.Exif();e[274]=6
        Image.fromarray(self.arr).save(b,exif=e)
        with self.assertRaises(ValueError): compare(a,b,self.rois)
if __name__=='__main__':unittest.main()
