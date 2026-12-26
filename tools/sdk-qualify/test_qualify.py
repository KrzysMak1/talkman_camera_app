# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib, subprocess, tempfile, unittest, zipfile
import qualify as q

class QualifyTest(unittest.TestCase):
    def test_exact_ordinary_git_checkout(self):
        with tempfile.TemporaryDirectory() as temp:
            path=pathlib.Path(temp)
            subprocess.run(['git','init','-q',str(path)],check=True)
            (path/'ordinary.txt').write_text('ordinary neutral fixture\n')
            subprocess.run(['git','-C',str(path),'add','ordinary.txt'],check=True)
            subprocess.run(['git','-C',str(path),'-c','user.name=Test','-c','user.email=test@example.invalid','commit','-qm','fixture'],check=True)
            commit=subprocess.check_output(['git','-C',str(path),'rev-parse','HEAD'],text=True).strip()
            tree=subprocess.check_output(['git','-C',str(path),'rev-parse','HEAD^{tree}'],text=True).strip()
            self.assertEqual(q.verify_checkout(path,commit,tree),(commit,tree))
            self.assertEqual((path/'ordinary.txt').read_text(),'ordinary neutral fixture\n')
    def test_toolchain_and_command_plan(self):
        self.assertEqual(q.java_major('openjdk version "17.0.13" 2024-10-15'),17)
        self.assertEqual(q.java_major('javac 17.0.13'),17)
        plan=q.gradle_command(pathlib.Path('/ordinary/project'),offline=True)
        for task in (':app:compileDebugJavaWithJavac',':app:compileDebugAndroidTestJavaWithJavac',':app:testDebugUnitTest',':app:assembleRelease'):
            self.assertIn(task,plan)
        self.assertIn('--offline',plan)
        self.assertIn('--rerun-tasks',plan)
        self.assertIn('--no-build-cache',plan)
        self.assertNotIn(':app:assembleDebug',plan)
        self.assertFalse(any('connected' in x or 'install' in x for x in plan))
        self.assertNotIn('--offline',q.gradle_command(pathlib.Path('/ordinary/project'),offline=False))
        dry=(" :ordinary ignored\n:app:compileDebugJavaWithJavac SKIPPED\n"
             ":app:compileDebugAndroidTestJavaWithJavac SKIPPED\n"
             ":app:testDebugUnitTest SKIPPED\n:app:packageRelease SKIPPED\n"
             ":app:assembleRelease SKIPPED\n")
        self.assertEqual(q.check_task_plan(dry),5)
        src=pathlib.Path(q.__file__).read_text()
        self.assertIn('":app:packageRelease",":app:assembleRelease"',src)
        self.assertIn('"signing" in name',src)
        build=src.split('def build(repo,tools,online=False):',1)[1]
        first=build.index('require_absent_artifact(apk)')
        dry=build.index('dry_run=subprocess.run')
        second=build.index('require_absent_artifact(apk)',first+1)
        actual=build.index('result=subprocess.run(command,cwd=repo,check=False)')
        created=build.index('if not apk.is_file() or apk.is_symlink():')
        self.assertTrue(first<dry<second<actual<created)
    def test_unsigned_zip_and_badging(self):
        with tempfile.TemporaryDirectory() as temp:
            path=pathlib.Path(temp)/'ordinary.apk'
            self.assertIsNone(q.require_absent_artifact(path))
            with zipfile.ZipFile(path,'w') as archive:
                archive.writestr('AndroidManifest.xml',b'ordinary fixture')
                archive.writestr('classes.dex',b'ordinary fixture')
            info=q.inspect_unsigned_zip(path)
            self.assertEqual(info['bytes'],path.stat().st_size)
            self.assertEqual(len(info['sha256']),64)
            self.assertEqual(q.parse_badging("package: name='org.lineageos.lumiacamera' versionCode='9670' versionName='fixture'\nsdkVersion:'24'\ntargetSdkVersion:'36'\n"),
                             {'package':'org.lineageos.lumiacamera','version_code':'9670','min_sdk':24,'target_sdk':36})
if __name__=='__main__':unittest.main()
