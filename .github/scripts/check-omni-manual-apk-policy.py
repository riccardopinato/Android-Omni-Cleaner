#!/usr/bin/env python3
"""Static guard: PR QA has read-only GitHub permissions and cannot publish APK."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def need(value: bool, message: str) -> None:
    if not value:
        raise SystemExit("FAIL OMNI_MANUAL_APK_POLICY: " + message)


def main() -> None:
    ci = (ROOT / ".github/workflows/android-ci.yml").read_text(encoding="utf-8")
    visual = (ROOT / ".github/workflows/omni-visual-capture.yml").read_text(encoding="utf-8")
    manual = (ROOT / ".github/workflows/omni-debug-apk-on-demand.yml").read_text(encoding="utf-8")
    need("permissions:\n  contents: read" in ci, "ordinary CI must be read only")
    need("permissions:\n  contents: read" in visual, "visual QA must be read only")
    need("gh release" not in ci and "gh release" not in visual, "auto PR QA cannot publish releases")
    need("  workflow_dispatch:" in manual, "manual entrypoint required")
    need("\n  push:" not in manual and "\n  pull_request:" not in manual, "on-demand APK cannot auto-trigger")
    need("permissions:\n  contents: write" in manual, "write only inside explicit manual workflow")
    need("source_sha:" in manual, "explicit immutable SHA required")
    need("git rev-parse HEAD" in manual, "must assert checked out SHA")
    need("--prerelease" in manual, "manual debug output must not become production release")
    need("omni-bento-v2-fast.yml" not in "\n".join(
        p.name for p in (ROOT / ".github/workflows").glob("*.yml")
    ), "legacy automatic APK workflow still active")
    print("OMNI_MANUAL_APK_POLICY_PASS")


if __name__ == "__main__":
    main()
