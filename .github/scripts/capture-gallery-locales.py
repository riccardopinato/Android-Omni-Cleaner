#!/usr/bin/env python3
"""Exercise the existing read-only Gallery carousel on the visual CI AVD."""
from __future__ import annotations

import hashlib
import itertools
import json
from pathlib import Path
import re
import runpy
import shutil
import statistics
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
PIXELS = runpy.run_path(str(Path(__file__).with_name("check-gallery-video-motion.py")))
LOCALES = ("en", "it", "es", "fr", "pt")
THEMES = {"light": "no", "dark": "yes"}
PKG = "com.riccardopinato.omnicleaner.debug"
PHOTO = "omni-qa-photo.jpg"
VIDEO = "omni-qa-landscape.mp4"
MEDIA = {
    PHOTO: (f"/sdcard/Pictures/OmniQA/{PHOTO}", "images"),
    VIDEO: (f"/sdcard/Movies/OmniQA/{VIDEO}", "video"),
}
FILTERS = {
    "all": "gallery_filter_all",
    "images": "gallery_filter_images",
    "videos": "gallery_filter_videos",
}
REQUIRED = (*FILTERS.values(), "gallery_load", "audit_gallery_options", "action_close", "gallery_video_play", "gallery_video_pause")


def sh(*args, timeout=30):
    return subprocess.check_output(args, timeout=timeout, stderr=subprocess.STDOUT).decode().strip()


def adb(*args, timeout=30):
    return sh("adb", *args, timeout=timeout)


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def strings(locale):
    assert locale in LOCALES
    qualifier = "values" if locale == "en" else f"values-{locale}"
    root = ET.parse(ROOT / "app/src/main/res" / qualifier / "strings.xml")
    values = {e.attrib["name"]: "".join(e.itertext()) for e in root.findall("string")}
    assert all(values.get(key, "").strip() for key in REQUIRED), locale
    return {key: values[key] for key in REQUIRED}


def exact(text, selected=False):
    words = r"\s+".join(map(re.escape, text.split()))
    prefix = r"^\s*(?:✓\s*)?" if selected else r"^\s*"
    return prefix + words + r"\s*$"


def scroll(selector, direction="DOWN", center=False):
    return {"scrollUntilVisible": {"element": selector, "direction": direction,
                                   "visibilityPercentage": 100, "timeout": 30000, "centerElement": center}}


def filter_selector(kind):
    return {"id": f"omni_gallery_filter_{kind}"}


def open_gallery():
    gallery = {"id": "omni_bento_v2_gallery"}
    return [{"launchApp": {"clearState": False, "stopApp": True}},
            scroll(gallery), {"tapOn": gallery}]


def open_media(kind, filename, labels):
    choose = filter_selector(kind)
    load = {"text": exact(labels["gallery_load"])}
    carousel = {"id": "omni_gallery_carousel_open"}
    selected = {"text": r"^\s*✓\s*" + exact(labels[FILTERS[kind]]).removeprefix(r"^\s*")}
    return [
        scroll(choose), {"tapOn": choose},
        {"extendedWaitUntil": {"visible": selected, "timeout": 10000}},
        scroll(load, "UP"), {"tapOn": load},
        # The accessibility tree can report the part intersecting the window
        # as 100% visible; center to keep the tap above Android system gestures.
        scroll(carousel, center=True), {"tapOn": carousel},
        {"assertVisible": {"text": exact(labels["action_close"])}},
        {"assertVisible": {"text": exact(filename)}},
    ]


def flow(case, labels):
    play = {"text": exact(labels["gallery_video_play"])}
    pause = {"text": exact(labels["gallery_video_pause"])}
    options = {"text": exact(labels["audit_gallery_options"])}
    steps = [
        *open_gallery(),
        # A clipped Compose tag may be reported as 100% visible while its
        # label is still below the scroll viewport (FR/light at 360dp/150%).
        # Center the actual label first; all three IDs and labels must still
        # fit simultaneously before capturing this viewport.
        scroll({"text": exact(labels[FILTERS["videos"]], selected=True)}, center=True),
        # Compose test tags and text need not share one node. Assert both
        # on this same viewport, without scrolling between the assertions.
        *({"assertVisible": filter_selector(k)} for k in FILTERS),
        *({"assertVisible": {"text": exact(labels[key], selected=True)}} for key in FILTERS.values()),
        {"takeScreenshot": f"{case}-filters"},
        *open_media("images", PHOTO, labels),
        {"takeScreenshot": f"{case}-photo"},
        {"tapOn": {"text": exact(labels["action_close"])}},
        # Keep the already loaded Gallery session; reopening the app here races
        # restoring the persisted image filter against the new video selection.
        # Once photos have loaded, the existing Gallery Options panel hides
        # the filters until explicitly reopened.
        scroll(options, "UP"), {"tapOn": options},
        *open_media("videos", VIDEO, labels),
        {"assertVisible": play},
        {"tapOn": play},
        {"extendedWaitUntil": {"visible": pause, "timeout": 60000}},
    ]
    # JSON values are valid YAML, including spaces, accents and literal regex.
    return f"appId: {PKG}\n---\n" + "\n".join(
        "- " + json.dumps(step, ensure_ascii=False) for step in steps
    ) + "\n"


def require_size(path):
    head = path.read_bytes()[:24]
    if (len(head) != 24 or head[:8] != b"\x89PNG\r\n\x1a\n"
            or head[12:16] != b"IHDR" or struct.unpack(">II", head[16:24]) != (360, 800)):
        raise ValueError(f"{path.name}: expected a real 360×800 screenshot")


def check_theme(path, theme):
    rgb = PIXELS["sample"](path)
    colors = [sum(rgb[i:i+3]) / 3 for y in range(54, 264) for x in range(12, 168)
              for i in [(y * PIXELS["WIDTH"] + x) * 3]]
    median = round(statistics.median(colors), 1)
    if not (median >= 155 if theme == "light" else median <= 115):
        raise ValueError(f"{path.name}: observed pixel brightness {median} does not match {theme}")
    return median


def check_photo(path):
    rgb = PIXELS["sample"](path)
    magenta = cyan = 0
    for y in range(80, 240):
        for x in range(24, 156):
            i = (y * PIXELS["WIDTH"] + x) * 3
            r, g, b = rgb[i:i+3]
            magenta += r >= 160 and g <= 100 and b >= 120
            cyan += r <= 65 and g >= 140 and b >= 155
    if min(magenta, cyan) < 1000:
        raise ValueError(f"{path.name}: photo fixture pixels not proved (magenta={magenta}, cyan={cyan})")
    return {"magenta": magenta, "cyan": cyan}


def raw_frame(path):
    path.write_bytes(subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20))
    require_size(path)


def try_scan(path, kind):
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
        "-d", "file://" + path)
    for _ in range(15):
        if Path(path).name in adb("shell", "content", "query", "--uri",
                                  f"content://media/external/{kind}/media", "--projection", "_display_name"):
            return
        time.sleep(1)
    raise RuntimeError(f"Synthetic fixture was not indexed: {path}")


def manifest(name, value, dest):
    (dest / name).write_text(json.dumps(value, indent=2, ensure_ascii=False) + "\n")


def capture(root, sha):
    serial = adb("get-serialno")
    if not re.fullmatch(r"emulator-\d+", serial) or not any(
            adb("shell", "getprop", k) == "1" for k in ("ro.boot.qemu", "ro.kernel.qemu")):
        raise RuntimeError("Gallery matrix accepts only the existing disposable Android AVD")
    if sh("git", "-C", str(ROOT), "rev-parse", "HEAD") != sha:
        raise RuntimeError("Gallery matrix must match the exact checked-out head")
    output = root / "gallery-locales"
    output.mkdir()
    video = root / "video-fixture.mp4"
    photo = output / "photo-fixture.jpg"
    sh("ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i",
       "color=c=0xE020C0:size=480x640:rate=1,drawbox=x=240:y=0:w=240:h=640:color=0x00CFEF:t=fill",
       "-frames:v", "1", "-q:v", "2", "-threads", "1", str(photo))
    photo_path, photo_kind = MEDIA[PHOTO]
    adb("shell", "mkdir", "-p", str(Path(photo_path).parent))
    adb("push", str(photo), photo_path)
    try_scan(photo_path, photo_kind)
    fixture_hashes = {PHOTO: digest(photo), VIDEO: digest(video)}
    for filename, (path, _) in MEDIA.items():
        if adb("shell", "sha256sum", path).split()[0] != fixture_hashes[filename]:
            raise RuntimeError(f"Synthetic fixture digest mismatch on device: {filename}")

    adb("shell", "wm", "size", "360x800")
    adb("shell", "wm", "density", "160")
    adb("shell", "settings", "put", "system", "font_scale", "1.5")
    density = adb("shell", "wm", "density").splitlines()[-1]
    size = adb("shell", "wm", "size").splitlines()[-1]
    scale = adb("shell", "settings", "get", "system", "font_scale")
    if not (size.endswith(": 360x800") and density.endswith(": 160") and scale == "1.5"):
        raise RuntimeError(f"Wrong viewport: {size}, {density}, {scale}")
    result = {"sourceSha": sha, "serial": serial, "widthDp": 360, "fontScale": scale,
              "fixtureSha256": fixture_hashes, "cases": [], "failures": []}
    try:
        for locale, theme in itertools.product(LOCALES, THEMES):
            case = f"{locale}-{theme}"
            try:
                adb("shell", "cmd", "locale", "set-app-locales", PKG, "--user", "0", "--locales", locale)
                observed_locale = adb("shell", "cmd", "locale", "get-app-locales", PKG, "--user", "0")
                if f"[{locale}]" not in observed_locale:
                    raise RuntimeError(f"LocaleManager did not select {locale}: {observed_locale}")
                adb("shell", "cmd", "uimode", "night", THEMES[theme])
                observed_theme = adb("shell", "cmd", "uimode", "night")
                if not observed_theme.endswith(": " + THEMES[theme]):
                    raise RuntimeError(f"UiModeManager did not select {theme}: {observed_theme}")
                labels = strings(locale)
                case_yaml = output / f"{case}.yaml"
                case_yaml.write_text(flow(case, labels), encoding="utf-8")
                diagnostics = root / f"maestro-gallery-{case}"
                diagnostics.mkdir()
                with (output / f"{case}.log").open("w") as log:
                    run = subprocess.run(["maestro", "test", "--test-output-dir", str(diagnostics), str(case_yaml)],
                                         timeout=195, stdout=log, stderr=subprocess.STDOUT, text=True)
                print((output / f"{case}.log").read_text()[-5000:], flush=True)
                run.check_returncode()
                screenshots = []
                for view in ("filters", "photo"):
                    filename = f"{case}-{view}.png"
                    matches = list(diagnostics.rglob(filename))
                    if len(matches) != 1:
                        raise RuntimeError(f"Expected one genuine {filename} from Maestro, got {len(matches)}")
                    dest = output / filename
                    shutil.copyfile(matches[0], dest)
                    require_size(dest)
                    screenshots.append(dest)
                filters, still = screenshots
                median = check_theme(filters, theme)
                photo_pixels = check_photo(still)
                video_first, video_next = (output / f"{case}-video{suffix}.png" for suffix in ("", "-later"))
                raw_frame(video_first)
                time.sleep(1.0)
                raw_frame(video_next)
                PIXELS["check_motion"](video_first, video_next, f"LOCALE_{locale.upper()}_{theme.upper()}")
                assert digest(video_first) != digest(video_next)
                result["cases"].append({
                    "locale": locale, "theme": theme, "observedLocale": observed_locale,
                    "observedNightMode": observed_theme, "assertedVisibleText": labels,
                    "filterMedianBrightness": median, "photoPixels": photo_pixels,
                    "screenshots": {p.name: digest(p) for p in (*screenshots, video_first, video_next)},
                })
                manifest("matrix-partial.json", result, output)
                print(f"OMNI_GALLERY_VISUAL_LOCALE_PASS locale={locale} theme={theme} fontScale={scale}", flush=True)
            except (AssertionError, OSError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
                result["failures"].append({"locale": locale, "theme": theme, "error": str(error)})
                try:
                    raw_frame(output / f"{case}-failure.png")
                    failure_xml = f"/sdcard/omni-qa-{case}-failure.xml"
                    adb("shell", "uiautomator", "dump", failure_xml)
                    (output / f"{case}-failure.xml").write_text(adb("shell", "cat", failure_xml))
                except (OSError, ValueError, subprocess.SubprocessError) as diagnostic_error:
                    print(f"{case}: diagnostic capture failed: {diagnostic_error}", flush=True)
                manifest("matrix-partial.json", result, output)
                print(f"OMNI_GALLERY_VISUAL_LOCALE_FAIL {case}: {error}", flush=True)
    finally:
        # On failure the outer capture trap needs this window, not Launcher.
        if len(result["cases"]) == len(LOCALES) * len(THEMES):
            adb("shell", "am", "force-stop", PKG)
            adb("shell", "cmd", "uimode", "night", "no")
    assert len(result["cases"]) == len(LOCALES) * len(THEMES)
    manifest("matrix.json", result, output)
    print("OMNI_GALLERY_FIVE_LOCALES_PASS cases=10 photo=10 videoMotion=10 widthDp=360 fontScale=1.5")


if __name__ == "__main__":
    capture(Path(sys.argv[1]), sys.argv[2])
