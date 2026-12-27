#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Owner-local exact Talkman camera source/SDK qualification; never deploys."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile

DEFAULT_SOURCE="29"
# Reviewed immutable source pairs only; these labels are not Git refs.
SOURCE_PINS={
    "29":("319fa456826a41c37afc700ee06048d3a3a181f2",
          "f89461efd19d8005dcccfc84a4e8509fcdc3b899"),
    "31":("db0fd4c1b48dd172741682bf8444e998c58b62c7",
          "bc96bd46be2e6e746dc134d11f4167501390d0fd"),
    "35":("ffd88f6a4518d0f88ef60d1af414c45545de53b8",
          "87c6141d45154a054eea9c183376d84c2bf3ced1"),
    "40":("bc7aa8b9f5311cec2a056cacd5b0ba4e38294554",
          "baf1c0711a3be04aa718f2598c16805ef4883300"),
    "42":("67fc26d5bd71bef60f54887a1d4a32c07722bb8d",
          "f672b76bb277a695079942090822c427bbea6eb3"),
    "45":("0050be77a6c1f99fc7cdd04d0e1561687d011438",
          "063c34dd287495b06de610e8a2111946acbf6f79"),
    "47":("f4359e10572236d95fd41d7c999d458d402641a3",
          "0bb6e1626b9dd0687af23a12f202512d62cada42"),
    "49":("32d54aed240965ede4e2bb101608b0ee0257d967",
          "89f625186523eb747d53d1427cc3a2fd1b8fbc40"),
    "52":("3eafac5bb51240c4ec9fb8d02eff2b595cd52b08",
          "c1b2757606c6ea2f6922390850b27bdaf9e47486"),
}
PIN_CONFIG={
    "app/build.gradle":"e88ead2dc9eac3cc32fef5123bcaec03343d0234",
    "app/src/main/AndroidManifest.xml":"2a3cc5f7bf123ad79f9ba3093aac48095ead1117",
    "settings.gradle":"7cfc1a33deee535f197efe5bf004996d438e949e",
    "gradlew":"9d82f78915133e1c35a6ea51252590fb38efac2f",
    "build.gradle":"2f6dfa9adfe1e1b6808de4360bee18bfe4741a80",
    "gradle.properties":"d7b522bdd9d130ee86993ddadd09e77a4ad585ea",
    "gradle/wrapper/gradle-wrapper.properties":"a7710a58d9a6ee7233c099ff8e19ed65d493420b",
    "gradle/wrapper/gradle-wrapper.jar":"13372aef5e24af05341d49695ee84e5f9b594659",
}
PACKAGE="org.lineageos.lumiacamera"
VERSION_CODE="9674"

class QualificationError(Exception):
    pass

def _git(repo,*args):
    env=dict(os.environ,GIT_OPTIONAL_LOCKS="0")
    result=subprocess.run(["git","-C",str(repo),"-c","core.fsmonitor=false",*args],
                          capture_output=True,text=True,env=env,check=False)
    if result.returncode:
        raise QualificationError("git checkout query failed")
    return result.stdout.strip()

def source_pin(source):
    if source not in SOURCE_PINS:
        raise QualificationError("select a reviewed immutable source pin")
    return SOURCE_PINS[source]

def _verify_checkout_identity(repo,commit,tree):
    if Path(_git(repo,"rev-parse","--show-toplevel")).resolve()!=repo.resolve():
        raise QualificationError("provide the exact checkout root")
    actual_commit=_git(repo,"rev-parse","HEAD")
    actual_tree=_git(repo,"rev-parse","HEAD^{tree}")
    if (actual_commit,actual_tree)!=(commit,tree):
        raise QualificationError("checkout commit/tree differs from pinned source")
    if _git(repo,"status","--porcelain","--untracked-files=normal"):
        raise QualificationError("checkout must be clean")
    entries=_git(repo,"ls-files","-v").splitlines()
    if any(line.startswith("S ") or (line and line[0].islower()) for line in entries):
        raise QualificationError("checkout has skipped or assume-unchanged tracked files")
    return actual_commit,actual_tree

def verify_checkout(repo,source=DEFAULT_SOURCE):
    commit,tree=source_pin(source)
    actual_commit,actual_tree=_verify_checkout_identity(repo,commit,tree)
    # These bytes are independently identical at all reviewed pins.
    for rel,expected in PIN_CONFIG.items():
        if _git(repo,"hash-object","--no-filters",rel)!=expected:
            raise QualificationError("tracked build config or wrapper differs from pin")
    # No unreviewed sdk.dir override; use an isolated clean checkout with env SDK.
    if (repo/"local.properties").exists() or (repo/"local.properties").is_symlink():
        raise QualificationError("use a clean checkout without local.properties; set ANDROID_HOME")
    return actual_commit,actual_tree

def java_major(text):
    match=re.search(r'(?:version\s+"|javac\s+)(\d+)',text)
    return int(match.group(1)) if match else None

def _version(executable):
    result=subprocess.run([str(executable),"-version"],capture_output=True,text=True,check=False)
    if result.returncode:
        raise QualificationError("JDK version check failed")
    return java_major(result.stdout+"\n"+result.stderr)

def _required(path):
    if not path.is_file():
        raise QualificationError("required local SDK/JDK file missing")
    return path

def _sdk_property(path,name,expected):
    text=_required(path).read_text(encoding="utf-8")
    match=re.search(r"^"+re.escape(name)+r"\s*=\s*(.*?)\s*$",text,re.M)
    if not match or match.group(1)!=expected:
        raise QualificationError("SDK installed package revision differs from requirement")

def verify_toolchain(repo):
    java_home=os.environ.get("JAVA_HOME")
    sdk_home=os.environ.get("ANDROID_HOME")
    if not java_home or not sdk_home:
        raise QualificationError("set JAVA_HOME and ANDROID_HOME explicitly")
    jdk=Path(java_home).resolve()
    sdk=Path(sdk_home).resolve()
    if os.environ.get("ANDROID_SDK_ROOT") and Path(os.environ["ANDROID_SDK_ROOT"]).resolve()!=sdk:
        raise QualificationError("ANDROID_HOME and ANDROID_SDK_ROOT differ")
    if _version(_required(jdk/"bin/java"))!=17 or _version(_required(jdk/"bin/javac"))!=17:
        raise QualificationError("JDK 17 java and javac required")
    platform=sdk/"platforms/android-36"
    _required(platform/"android.jar")
    _sdk_property(platform/"source.properties","AndroidVersion.ApiLevel","36")
    # AGP 8.13 defaults to 35.0.0; this project does not override it.
    default_tools=sdk/"build-tools/35.0.0"
    _sdk_property(default_tools/"source.properties","Pkg.Revision","35.0.0")
    _required(default_tools/"aapt2")
    # The current README specifies 36.0.0; use it for artifact inspection only.
    tools=sdk/"build-tools/36.0.0"
    _sdk_property(tools/"source.properties","Pkg.Revision","36.0.0")
    _required(tools/"aapt2")
    _required(tools/"apksigner")
    _required(repo/"gradlew")
    return tools

def gradle_command(repo,offline=True):
    command=[str(repo/"gradlew"),"--no-daemon","--rerun-tasks","--no-build-cache"]
    if offline:
        command.append("--offline")
    return command+[":app:compileDebugJavaWithJavac",":app:compileDebugAndroidTestJavaWithJavac",
                    ":app:testDebugUnitTest",":app:assembleRelease"]

def check_task_plan(text):
    """Require the requested tasks and refuse device/debug-package/sign tasks."""
    tasks=set(re.findall(r"^(:[^\s]+)\s+SKIPPED\s*$",text,re.M))
    required={":app:compileDebugJavaWithJavac",":app:compileDebugAndroidTestJavaWithJavac",
              ":app:testDebugUnitTest",":app:packageRelease",":app:assembleRelease"}
    if not required.issubset(tasks):
        raise QualificationError("Gradle dry-run did not list all required tasks")
    for item in tasks:
        name=item.rsplit(":",1)[-1].lower()
        if ("signing" in name or name.startswith(("sign","connected","install","uninstall")) or
                name in ("packagedebug","packagedebugandroidtest","assembledebug","assembledebugandroidtest")):
            raise QualificationError("Gradle dry-run includes signing/device/debug APK packaging")
    return len(tasks)

def parse_badging(text):
    package=re.search(r"^package: name='([^']+)' versionCode='([^']+)'",text,re.M)
    minimum=re.search(r"^sdkVersion:'(\d+)'",text,re.M)
    target=re.search(r"^targetSdkVersion:'(\d+)'",text,re.M)
    if not package or not minimum or not target:
        raise QualificationError("required APK badging fields unavailable")
    return {"package":package.group(1),"version_code":package.group(2),
            "min_sdk":int(minimum.group(1)),"target_sdk":int(target.group(1))}

def inspect_unsigned_zip(path):
    with zipfile.ZipFile(path) as archive:
        if archive.testzip() is not None or len(set(archive.namelist()))!=len(archive.namelist()):
            raise QualificationError("APK archive integrity check failed")
        names=archive.namelist()
        if "AndroidManifest.xml" not in names or "classes.dex" not in names:
            raise QualificationError("APK archive lacks required entries")
        if any(name.upper().startswith("META-INF/") and
               name.upper().endswith((".SF",".RSA",".DSA",".EC")) for name in names):
            raise QualificationError("APK contains v1 signing metadata; not expected")
        if archive.start_dir>=16:
            with path.open("rb") as fp:
                fp.seek(archive.start_dir-16)
                if fp.read(16)==b"APK Sig Block 42":
                    raise QualificationError("APK contains signing block; not expected")
    digest=hashlib.sha256()
    with path.open("rb") as fp:
        for block in iter(lambda:fp.read(1024*1024),b""):
            digest.update(block)
    return {"bytes":path.stat().st_size,"sha256":digest.hexdigest()}

def require_absent_artifact(path):
    # Refuse even a dangling symlink; never remove a pre-existing artifact.
    if path.exists() or path.is_symlink():
        raise QualificationError("expected APK already exists; use a fresh checkout, never delete via helper")

def build(repo,tools,online=False,source=DEFAULT_SOURCE):
    # No debug APK packaging, connected tests, signing tasks, or device commands.
    verify_checkout(repo,source)
    apk=repo/"app/build/outputs/apk/release/app-release-unsigned.apk"
    require_absent_artifact(apk)
    command=gradle_command(repo,offline=not online)
    dry_run=subprocess.run(command+["--dry-run","--console=plain"],cwd=repo,
                           capture_output=True,text=True,check=False)
    if dry_run.returncode:
        raise QualificationError("Gradle dry-run failed (SDK/dependency/configuration unqualified)")
    task_count=check_task_plan(dry_run.stdout)
    verify_checkout(repo,source)
    # A dry-run must not produce the output. Only an absent-to-present
    # artifact transition across the actual successful build qualifies.
    require_absent_artifact(apk)
    result=subprocess.run(command,cwd=repo,check=False)
    if result.returncode:
        raise QualificationError("Gradle compile/test/unsigned release task failed")
    if not apk.is_file() or apk.is_symlink():
        raise QualificationError("new unsigned release APK missing or not an ordinary file")
    info=inspect_unsigned_zip(apk)
    badging=subprocess.run([str(tools/"aapt2"),"dump","badging",str(apk)],
                           capture_output=True,text=True,check=False)
    if badging.returncode:
        raise QualificationError("aapt2 package metadata check failed")
    metadata=parse_badging(badging.stdout)
    if metadata!={"package":PACKAGE,"version_code":VERSION_CODE,"min_sdk":24,"target_sdk":36}:
        raise QualificationError("APK package/version/SDK differs from pinned source")
    verify=subprocess.run([str(tools/"apksigner"),"verify",str(apk)],
                          stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,check=False)
    if verify.returncode==0:
        raise QualificationError("APK unexpectedly verifies as signed")
    verify_checkout(repo,source)
    return {"planned_gradle_tasks":task_count,
            "artifact":"app/build/outputs/apk/release/app-release-unsigned.apk",
            "artifact_info":info,"badging":metadata,
            "release_signing":"unsigned expected; signature does not verify",
            "android_instrumentation":"compiled only; not executed"}

def argument_parser():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo",required=True,type=Path,help="clean exact selected checkout root")
    parser.add_argument("--source",choices=tuple(SOURCE_PINS),default=DEFAULT_SOURCE,
                        help="reviewed immutable app source (default: 29)")
    parser.add_argument("--build",action="store_true",help="explicitly run local build tasks")
    parser.add_argument("--online",action="store_true",help="permit Gradle dependency resolution with --build")
    return parser

def main(argv=None):
    parser=argument_parser()
    args=parser.parse_args(argv)
    if args.online and not args.build:
        parser.error("--online requires --build")
    try:
        repo=args.repo.resolve()
        commit,tree=verify_checkout(repo,args.source)
        tools=verify_toolchain(repo)
        result={"source_pin":args.source,"commit":commit,"tree":tree,"jdk":17,"gradle_wrapper":"8.13","agp":"8.13.2",
                "compile_sdk":36,"agp_default_build_tools":"35.0.0",
                "artifact_inspection_build_tools":"36.0.0",
                "mode":"build" if args.build else "check-only",
                "android_instrumentation":"not executed"}
        if args.build:
            result.update(build(repo,tools,args.online,args.source))
        print(json.dumps(result,indent=2))
    except (QualificationError,OSError,zipfile.BadZipFile) as exc:
        parser.exit(1,"qualification incomplete: "+str(exc)+"\n")
    return 0
if __name__=="__main__":
    raise SystemExit(main())
