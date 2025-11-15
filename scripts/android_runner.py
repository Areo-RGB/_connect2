#!/usr/bin/env python3
"""
android_runner.py

Syncs the repo, builds the Android app using the Gradle wrapper, installs the APK to a device
with adb, and optionally launches the app or opens the project in Android Studio.

Usage examples:
  python3 scripts/android_runner.py --all
  python3 scripts/android_runner.py --sync --build --install --run
  python3 scripts/android_runner.py --studio

It attempts to detect the Android SDK path from `local.properties` (if present) or the
`ANDROID_HOME`/`ANDROID_SDK_ROOT` environment variables. Gradle wrapper detection is automatic
(`gradlew` on Unix, `gradlew.bat` on Windows).
"""
from __future__ import annotations

import argparse
import os
import platform
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Optional, Tuple


ROOT = Path(__file__).resolve().parents[1]
APP_DIR = ROOT / "app"


def run(cmd, cwd: Optional[Path] = None, env=None, check=True):
    print(f"$ {' '.join(cmd)} (cwd={cwd or Path.cwd()})")
    proc = subprocess.Popen(
        cmd,
        cwd=str(cwd) if cwd else None,
        env=env,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
    )
    assert proc.stdout
    try:
        for line in proc.stdout:
            print(line, end="")
    except Exception:
        pass
    proc.wait()
    if check and proc.returncode != 0:
        raise subprocess.CalledProcessError(proc.returncode, cmd)
    return proc.returncode


def detect_gradlew() -> str:
    # On Windows prefer gradlew.bat, otherwise gradlew
    if platform.system() == "Windows":
        gw = ROOT / "gradlew.bat"
    else:
        gw = ROOT / "gradlew"
    if gw.exists():
        return str(gw)
    # fallback to gradle in PATH
    exe = "gradle.bat" if platform.system() == "Windows" else "gradle"
    if shutil.which(exe):
        return exe
    raise FileNotFoundError("Could not find gradlew wrapper or gradle in PATH")


def parse_local_properties() -> dict:
    props = {}
    p = ROOT / "local.properties"
    if not p.exists():
        return props
    for line in p.read_text(encoding="utf-8", errors="ignore").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        if "=" in line:
            k, v = line.split("=", 1)
            props[k.strip()] = v.strip()
    return props


def find_apk(variant: str = "debug") -> Optional[Path]:
    # common location
    globs = [
        APP_DIR / f"build/outputs/apk/{variant}/*.apk",
        APP_DIR / f"build/outputs/apk/*/{variant}/*.apk",
        APP_DIR / f"build/outputs/apk/*/*.apk",
    ]
    from glob import glob

    for g in globs:
        matches = glob(str(g))
        if matches:
            # pick newest
            paths = [Path(m) for m in matches]
            paths.sort(key=lambda p: p.stat().st_mtime, reverse=True)
            return paths[0]
    return None


def adb_path_from_props(props: dict) -> Optional[str]:
    # local.properties may define sdk.dir or android.sdk.path
    sdk = props.get("sdk.dir") or props.get("android.sdk.path")
    if sdk:
        sdk_path = Path(sdk.replace('\\', '/'))
        candidates = [sdk_path / "platform-tools" / "adb", sdk_path / "platform-tools" / "adb.exe"]
        for c in candidates:
            if c.exists():
                return str(c)
    # fallback to PATH
    adb = shutil.which("adb")
    if adb:
        return adb
    return None


def parse_package_and_launcher(manifest_path: Path) -> Tuple[Optional[str], Optional[str]]:
    try:
        tree = ET.parse(str(manifest_path))
        root = tree.getroot()
        pkg = root.attrib.get("package")
        # find activity with MAIN/LAUNCHER
        ns = {"android": "http://schemas.android.com/apk/res/android"}
        for app in root.findall("application"):
            for activity in app.findall("activity") + app.findall("activity-alias"):
                for intent in activity.findall("intent-filter"):
                    has_main = False
                    has_launcher = False
                    for action in intent.findall("action"):
                        if action.attrib.get("{http://schemas.android.com/apk/res/android}name") == "android.intent.action.MAIN":
                            has_main = True
                    for cat in intent.findall("category"):
                        if cat.attrib.get("{http://schemas.android.com/apk/res/android}name") == "android.intent.category.LAUNCHER":
                            has_launcher = True
                    if has_main and has_launcher:
                        name = activity.attrib.get("{http://schemas.android.com/apk/res/android}name")
                        if name:
                            # resolve relative names
                            if name.startswith(".") and pkg:
                                name = pkg + name
                            elif "." not in name and pkg:
                                name = pkg + "." + name
                            return pkg, name
        return pkg, None
    except Exception:
        return None, None


def open_android_studio():
    # Try common studio launchers
    for cmd in ("studio", "studio.sh", "android-studio", "snap run android-studio"):
        which = shutil.which(cmd.split()[0])
        if which:
            try:
                subprocess.Popen([cmd, str(ROOT)])
                print("Launched Android Studio.")
                return
            except Exception:
                pass
    print("Could not auto-launch Android Studio. Please open the project in Studio manually:")
    print(f"  {ROOT}")


def git_sync():
    run(["git", "fetch", "--all"] , cwd=ROOT)
    run(["git", "pull"], cwd=ROOT)


def gradle_build(task: str = "assembleDebug"):
    gw = detect_gradlew()
    cmd = [gw, task]
    # On Unix ensure wrapper is executable
    if platform.system() != "Windows":
        try:
            os.chmod(gw, 0o755)
        except Exception:
            pass
    run(cmd, cwd=ROOT)


def adb_install(apk: Path, adb_path: Optional[str], device: Optional[str] = None):
    if not apk.exists():
        raise FileNotFoundError(f"APK not found: {apk}")
    adb = adb_path or shutil.which("adb")
    if not adb:
        raise FileNotFoundError("adb not found (not in PATH and not in local.properties)")
    cmd = [adb, "-s", device] if device else [adb]
    cmd += ["install", "-r", str(apk)]
    # remove '-s' if device is None
    if device is None and "-s" in cmd:
        cmd = [c for c in cmd if c != "-s"]
    run(cmd)


def adb_run(package: str, activity: Optional[str], adb_path: Optional[str], device: Optional[str] = None):
    adb = adb_path or shutil.which("adb")
    if not adb:
        raise FileNotFoundError("adb not found (not in PATH and not in local.properties)")
    if not activity:
        # try simple start
        cmd = [adb]
        if device:
            cmd += ["-s", device]
        cmd += ["shell", "monkey", "-p", package, "-c", "android.intent.category.LAUNCHER", "1"]
        run(cmd)
        return
    comp = f"{package}/{activity}" if not activity.startswith(package) else activity
    cmd = [adb]
    if device:
        cmd += ["-s", device]
    cmd += ["shell", "am", "start", "-n", comp]
    run(cmd)


def main(argv=None):
    p = argparse.ArgumentParser(description="Sync, build, install and run Android app")
    p.add_argument("--sync", action="store_true", help="git fetch && git pull")
    p.add_argument("--build", action="store_true", help="Run Gradle build (assembleDebug by default)")
    p.add_argument("--install", action="store_true", help="Install APK to adb device")
    p.add_argument("--run", action="store_true", help="Launch app on device after install")
    p.add_argument("--studio", action="store_true", help="Open project in Android Studio")
    p.add_argument("--all", action="store_true", help="Do sync, build, install, run in sequence")
    p.add_argument("--device", help="ADB device serial (passed to adb -s)")
    p.add_argument("--task", default="assembleDebug", help="Gradle task to run (default: assembleDebug)")
    p.add_argument("--apk", help="Path to APK to install (optional). If not provided script attempts to find it.")
    p.add_argument("--package", help="App package name (optional). If not provided script tries to parse it from AndroidManifest.xml")
    p.add_argument("--activity", help="Main activity name (optional). If not provided script tries to parse it from AndroidManifest.xml")
    args = p.parse_args(argv)

    props = parse_local_properties()
    adb_path = adb_path_from_props(props)

    if args.all:
        args.sync = args.build = args.install = args.run = True

    try:
        if args.sync:
            git_sync()

        if args.studio:
            open_android_studio()

        if args.build:
            gradle_build(args.task)

        apk_path = Path(args.apk) if args.apk else find_apk("debug")
        if args.install:
            if not apk_path:
                raise FileNotFoundError("APK not found; build the project first or pass --apk")
            adb_install(apk_path, adb_path, args.device)

        if args.run:
            manifest_candidates = [APP_DIR / "src/main/AndroidManifest.xml", APP_DIR / "src/main/AndroidManifest.xml"]
            pkg = args.package
            act = args.activity
            if (not pkg or not act) and manifest_candidates:
                for m in manifest_candidates:
                    if m.exists():
                        parsed_pkg, parsed_act = parse_package_and_launcher(m)
                        if parsed_pkg and not pkg:
                            pkg = parsed_pkg
                        if parsed_act and not act:
                            # parsed_act might be fully-qualified; convert to component activity name
                            if parsed_act.startswith(pkg):
                                act = parsed_act[len(pkg) + 1 :]
                            else:
                                act = parsed_act
                        break
            if not pkg:
                raise ValueError("Package name unknown. Provide --package or ensure AndroidManifest.xml is present")
            adb_run(pkg, act, adb_path, args.device)

        print("Done.")
    except subprocess.CalledProcessError as e:
        print(f"Command failed with exit code {e.returncode}: {e.cmd}")
        sys.exit(e.returncode)
    except Exception as e:
        print(f"Error: {e}")
        sys.exit(2)


if __name__ == "__main__":
    main()
