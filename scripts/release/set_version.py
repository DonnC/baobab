#!/usr/bin/env python3
"""Write the framework version everywhere it appears.

The framework, Desk, the CLI and the SDKs share one version, kept in the VERSION file at the repository root.
Apps keep their own versions; the example apps only follow the framework version of their parent POM.

    python3 scripts/release/set_version.py 0.2.0   # set a new version, then commit
    python3 scripts/release/set_version.py --check # fail if any file disagrees with VERSION
"""
from __future__ import annotations

import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SEMVER = re.compile(r"\d+\.\d+\.\d+(?:-[0-9A-Za-z.]+)?")

# Maven: the project's own <version>, or the baobab-parent <parent> version.
POM_OWN = ["pom.xml", "sdk/java/rpa/pom.xml"]
POM_PARENT = ["baobab-core/pom.xml", "extensions/baobab-ai/pom.xml", "baobab-server/pom.xml"]
PYPROJECT = ["baobab-cli/pyproject.toml", "sdk/python/rpa/pyproject.toml"]
PACKAGE_JSON = ["desk/package.json", "sdk/typescript/portal/package.json", "sdk/typescript/ui/package.json",
                "desk/projects/ui-angular/package.json"]
PY_INIT = "baobab-cli/src/baobab_cli/__init__.py"


def _own_pom(text: str, version: str | None) -> tuple[str, str]:
    """The first <version> after </parent> (or after <artifactId> when there is no parent)."""
    start = text.find("</parent>")
    start = 0 if start < 0 else start
    match = re.compile(r"<version>([^<]+)</version>").search(text, start)
    if version is None:
        return text, match.group(1)
    return text[:match.start(1)] + version + text[match.end(1):], match.group(1)


def _parent_pom(text: str, version: str | None) -> tuple[str, str]:
    match = re.search(r"(<artifactId>baobab-parent</artifactId>\s*<version>)([^<]+)(</version>)", text)
    if version is None:
        return text, match.group(2)
    return text[:match.start(2)] + version + text[match.end(2):], match.group(2)


def _pyproject(text: str, version: str | None) -> tuple[str, str]:
    match = re.search(r'(?m)^version = "([^"]+)"', text)
    if version is None:
        return text, match.group(1)
    return text[:match.start(1)] + version + text[match.end(1):], match.group(1)


def _py_init(text: str, version: str | None) -> tuple[str, str]:
    match = re.search(r'__version__ = "([^"]+)"', text)
    if version is None:
        return text, match.group(1)
    return text[:match.start(1)] + version + text[match.end(1):], match.group(1)


def _sdk_pin(text: str, version: str | None) -> tuple[str, str]:
    match = re.search(r'"baobab-rpa-sdk==([^"]+)"', text)
    if version is None:
        return text, match.group(1)
    return text[:match.start(1)] + version + text[match.end(1):], match.group(1)


def _package_json(text: str, version: str | None) -> tuple[str, str]:
    match = re.search(r'(?m)^  "version": "([^"]+)"', text)
    if version is None:
        return text, match.group(1)
    return text[:match.start(1)] + version + text[match.end(1):], match.group(1)


def _shipped_apps(file: str, marker: str) -> list[str]:
    """Files of the apps in this repository that follow the framework version. Apps in their own repository are left alone."""
    listed = subprocess.run(["git", "ls-files", f"baobab-apps/*/{file}"], cwd=ROOT, capture_output=True, text=True, check=True)
    return [path for path in listed.stdout.split() if marker in (ROOT / path).read_text(encoding="utf-8")]


def targets() -> list[tuple[str, callable]]:
    return ([(path, _own_pom) for path in POM_OWN] + [(path, _parent_pom) for path in POM_PARENT]
            + [(path, _pyproject) for path in PYPROJECT] + [(path, _package_json) for path in PACKAGE_JSON]
            + [(PY_INIT, _py_init)]
            + [(path, _parent_pom) for path in _shipped_apps("pom.xml", "<artifactId>baobab-parent</artifactId>")]
            + [(path, _sdk_pin) for path in _shipped_apps("pyproject.toml", "baobab-rpa-sdk==")])


def current() -> str:
    return (ROOT / "VERSION").read_text(encoding="utf-8").strip()


def mismatches(expected: str) -> list[str]:
    found = []
    for path, edit in targets():
        _, value = edit((ROOT / path).read_text(encoding="utf-8"), None)
        if value != expected:
            found.append(f"{path}: {value}")
    return found


def set_version(version: str) -> None:
    if not SEMVER.fullmatch(version):
        raise SystemExit(f"{version} is not a version like 1.2.3 or 1.2.3-rc.1")
    (ROOT / "VERSION").write_text(version + "\n", encoding="utf-8")
    for path, edit in targets():
        file = ROOT / path
        text, _ = edit(file.read_text(encoding="utf-8"), version)
        file.write_text(text, encoding="utf-8")
    # Desk's lockfile repeats its own version; keep it in step without reformatting the file.
    lock = ROOT / "desk/package-lock.json"
    if lock.is_file():
        data = lock.read_text(encoding="utf-8")
        name = json.loads(data).get("name")
        data = re.sub(r'(^  "name": "%s",\n  "version": ")[^"]+' % re.escape(name), r"\g<1>" + version, data, count=1, flags=re.M)
        data = re.sub(r'(^    "": \{\n      "name": "%s",\n      "version": ")[^"]+' % re.escape(name), r"\g<1>" + version, data, count=1, flags=re.M)
        lock.write_text(data, encoding="utf-8")


def main(argv: list[str]) -> int:
    if argv == ["--check"]:
        wrong = mismatches(current())
        if wrong:
            print(f"VERSION is {current()}, but:\n  " + "\n  ".join(wrong))
            print("Run: python3 scripts/release/set_version.py " + current())
            return 1
        print(f"Every part is at {current()}.")
        return 0
    if len(argv) == 1 and not argv[0].startswith("-"):
        set_version(argv[0])
        print(f"Set version {argv[0]}. Review the diff, then commit.")
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
