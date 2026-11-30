#!/usr/bin/env python3
"""Fail-closed, exact-head PR scope gate for heavyweight Android QA.

Only an exclusively Markdown/text documentation PR may omit Gradle/emulator
steps. A source rename is checked with --no-renames so its removed origin is
also visible. Errors and unfamiliar files always require full QA.

The workflow/check jobs remain present (required-check friendly); a docs-only
PASS is explicitly a *scope exemption*, never an emulator test PASS.
"""
from __future__ import annotations

import os
from pathlib import Path
import re
import subprocess
import sys

SHA_RE = re.compile(r"[0-9a-f]{40}\Z")
ROOT_DOCUMENT = re.compile(r"[A-Za-z0-9_.-]+\.(?:md|txt)\Z")
NESTED_DOCUMENT = re.compile(r"docs/(?:[A-Za-z0-9_.-]+/)*[A-Za-z0-9_.-]+\.(?:md|txt)\Z")


def needs_heavy_tests(paths: list[str]) -> bool:
    """Any empty, unknown or executable/source change requires full QA."""
    return not paths or any(
        not (ROOT_DOCUMENT.fullmatch(path) or NESTED_DOCUMENT.fullmatch(path))
        for path in paths
    )


def self_test() -> None:
    assert not needs_heavy_tests(["README.md", "docs/RECOVERY.md"])
    assert not needs_heavy_tests(["STEP10_STORE_RELEASE_CERTIFICATION.md", "docs/nested/QA.txt"])
    assert needs_heavy_tests([])
    assert needs_heavy_tests(["README.md", "app/src/main/kotlin/Foo.kt"])
    assert needs_heavy_tests(["docs/move.md", "app/src/main/kotlin/Removed.kt"])
    assert needs_heavy_tests(["docs/file.yaml"])
    assert needs_heavy_tests(["PROJECT_BASELINE.yaml"])
    assert needs_heavy_tests([".github/scripts/classify-omni-ci-scope.py"])
    assert needs_heavy_tests([".github/workflows/android-ci.yml"])
    assert needs_heavy_tests(["docs/accepted.md", ".maestro/ui-redesign.yaml"])
    assert needs_heavy_tests(["docs/bad name.md"])
    print("OMNI_SCOPE_CLASSIFIER_SELF_TEST_PASS")


def git(*args: str) -> bytes:
    return subprocess.run(
        ["git", *args], check=True, stdout=subprocess.PIPE,
        stderr=subprocess.PIPE, timeout=45,
    ).stdout


def classify() -> tuple[bool, str]:
    if os.environ.get("GITHUB_EVENT_NAME") != "pull_request":
        return True, "non-PR event: full QA"
    base = os.environ.get("BASE_SHA", "")
    source = os.environ.get("OMNI_SOURCE_SHA", "")
    if not SHA_RE.fullmatch(base) or not SHA_RE.fullmatch(source):
        return True, "missing exact immutable base/source SHA"
    try:
        actual = git("rev-parse", "HEAD").decode("ascii").strip()
        if actual != source:
            return True, "checkout is not the exact PR source head"
        git("fetch", "--no-tags", "--depth=1", "origin", base)
        # Disabling rename detection includes *both* source path deletion and
        # documentation destination addition; never whitelist a code rename.
        data = git("diff", "--name-only", "--no-renames", "-z", base, source, "--")
        names = [os.fsdecode(name) for name in data.split(b"\0") if name]
    except (OSError, UnicodeError, subprocess.SubprocessError) as error:
        print(f"::warning::OMNI_SCOPE_FALLBACK_FULL_QA: {type(error).__name__}", file=sys.stderr)
        return True, "diff/fetch unavailable: fail closed to full QA"
    if needs_heavy_tests(names):
        return True, f"source, executable or mixed change ({len(names)} files)"
    return False, f"docs-only changes ({len(names)} files)"


def main() -> None:
    if "--self-test" in sys.argv[1:]:
        self_test()
        return
    heavy, reason = classify()
    print(f"OMNI_SCOPE: {'FULL_ANDROID_QA' if heavy else 'DOCS_ONLY_EXEMPTION'}: {reason}")
    output = os.environ.get("GITHUB_OUTPUT")
    if not output:
        raise SystemExit("GITHUB_OUTPUT unavailable: cannot safely classify")
    with Path(output).open("a", encoding="utf-8") as file:
        file.write(f"heavy_required={str(heavy).lower()}\n")
        file.write(f"reason={reason}\n")


if __name__ == "__main__":
    main()
