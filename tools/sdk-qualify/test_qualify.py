# SPDX-License-Identifier: GPL-3.0-or-later
import contextlib, io, json, pathlib, subprocess, tempfile, unittest, zipfile
from unittest import mock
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
            self.assertEqual(q._verify_checkout_identity(path,commit,tree),(commit,tree))
            self.assertEqual((path/'ordinary.txt').read_text(),'ordinary neutral fixture\n')
    def test_reviewed_source_pins(self):
        self.assertEqual(q.DEFAULT_SOURCE,"29")
        self.assertEqual(tuple(q.SOURCE_PINS), ("29","31","35","40","42","45","47","49","52"))
        self.assertEqual(q.source_pin("29"),("319fa456826a41c37afc700ee06048d3a3a181f2","f89461efd19d8005dcccfc84a4e8509fcdc3b899"))
        self.assertEqual(q.source_pin("31"),("db0fd4c1b48dd172741682bf8444e998c58b62c7","bc96bd46be2e6e746dc134d11f4167501390d0fd"))
        self.assertEqual(q.source_pin("35"),("ffd88f6a4518d0f88ef60d1af414c45545de53b8","87c6141d45154a054eea9c183376d84c2bf3ced1"))
        self.assertEqual(q.source_pin("40"),("bc7aa8b9f5311cec2a056cacd5b0ba4e38294554","baf1c0711a3be04aa718f2598c16805ef4883300"))
        self.assertEqual(q.source_pin("42"),("67fc26d5bd71bef60f54887a1d4a32c07722bb8d","f672b76bb277a695079942090822c427bbea6eb3"))
        self.assertEqual(q.source_pin("45"),("0050be77a6c1f99fc7cdd04d0e1561687d011438","063c34dd287495b06de610e8a2111946acbf6f79"))
        self.assertEqual(q.source_pin("47"),("f4359e10572236d95fd41d7c999d458d402641a3","0bb6e1626b9dd0687af23a12f202512d62cada42"))
        self.assertEqual(q.source_pin("49"),("32d54aed240965ede4e2bb101608b0ee0257d967","89f625186523eb747d53d1427cc3a2fd1b8fbc40"))
        self.assertEqual(q.source_pin("52"),("3eafac5bb51240c4ec9fb8d02eff2b595cd52b08","c1b2757606c6ea2f6922390850b27bdaf9e47486"))
        self.assertEqual(q.argument_parser().parse_args(["--repo","/ordinary/project"]).source,"29")
        self.assertEqual(q.argument_parser().parse_args(["--repo","/ordinary/project","--source","31"]).source,"31")
        self.assertEqual(q.argument_parser().parse_args(["--repo","/ordinary/project","--source","35"]).source,"35")
        self.assertEqual(q.argument_parser().parse_args(["--repo","/ordinary/project","--source","40"]).source,"40")
        self.assertEqual(q.argument_parser().parse_args(["--repo","/ordinary/project","--source","42"]).source,"42")
        self.assertEqual(q.argument_parser().parse_args(["--repo","/ordinary/project","--source","45"]).source,"45")
        self.assertEqual(q.argument_parser().parse_args(["--repo","/ordinary/project","--source","47"]).source,"47")
        self.assertEqual(q.argument_parser().parse_args(["--repo","/ordinary/project","--source","49"]).source,"49")
        self.assertEqual(q.argument_parser().parse_args(["--repo","/ordinary/project","--source","52"]).source,"52")
        src=pathlib.Path(q.__file__).read_text()
        self.assertIn("verify_checkout(repo,args.source)",src)
        self.assertIn("build(repo,tools,args.online,args.source)",src)
        self.assertIn("verify_checkout(repo,source)",src)
    def test_check_only_entrypoint_for_all_pins(self):
        # Source/toolchain checks are stubbed only here to exercise the real CLI
        # routing without a full Android checkout or SDK; no build is executed.
        for selection in (None, "29", "31", "35", "40", "42", "45", "47", "49", "52"):
            source = selection or "29"
            commit, tree = q.source_pin(source)
            repo = pathlib.Path("/ordinary/project").resolve()
            args = ["--repo", str(repo)]
            if selection is not None:
                args += ["--source", selection]
            with self.subTest(source=selection), mock.patch.object(
                    q, "verify_checkout", return_value=(commit, tree)) as checkout, mock.patch.object(
                    q, "verify_toolchain", return_value=repo/"sdk-tools") as toolchain, mock.patch.object(
                    q, "build") as build, contextlib.redirect_stdout(io.StringIO()) as output:
                self.assertEqual(q.main(args), 0)
                checkout.assert_called_once_with(repo, source)
                toolchain.assert_called_once_with(repo)
                build.assert_not_called()
                result = json.loads(output.getvalue())
                self.assertEqual((result["source_pin"], result["commit"], result["tree"]),
                                 (source, commit, tree))
                self.assertEqual(result["mode"], "check-only")
                self.assertEqual(result["android_instrumentation"], "not executed")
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
        build=src.split('def build(repo,tools,online=False,source=DEFAULT_SOURCE):',1)[1]
        first=build.index('require_absent_artifact(apk)')
        dry=build.index('dry_run=subprocess.run')
        second=build.index('require_absent_artifact(apk)',first+1)
        actual=build.index('result=subprocess.run(command,cwd=repo,check=False)')
        created=build.index('if not apk.is_file() or apk.is_symlink():')
        self.assertTrue(first<dry<second<actual<created)
        verify=[i for i in range(len(build)) if build.startswith("verify_checkout(repo,source)",i)]
        self.assertEqual(len(verify),3)
        self.assertTrue(verify[0]<first<dry<verify[1]<second<actual<created<verify[2])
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
