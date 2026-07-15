from __future__ import annotations

import os
import subprocess
from pathlib import Path
from shutil import which


MINIMUM_JAVA_MAJOR = 17


def resolve_java() -> str:
    candidates: list[Path] = []

    for env_name in ("JAVA_HOME", "JDK_HOME"):
        env_value = os.getenv(env_name)
        if env_value:
            candidates.append(Path(env_value) / "bin" / java_executable_name())

    if os.name == "nt":
        candidates.extend(
            [
                Path(r"C:\Program Files\Java\jdk-17.0.3.1\bin\java.exe"),
                Path(r"C:\Program Files\Common Files\Oracle\Java\javapath\java.exe"),
            ]
        )
        where_java = subprocess.run(
            ["where.exe", "java"],
            text=True,
            capture_output=True,
            check=False,
            shell=False,
        )
        if where_java.returncode == 0:
            candidates.extend(Path(line.strip()) for line in where_java.stdout.splitlines() if line.strip())
    else:
        discovered = which("java")
        if discovered:
            candidates.append(Path(discovered))

    seen: set[Path] = set()
    for candidate in candidates:
        resolved = candidate.expanduser()
        if resolved in seen or not resolved.exists():
            continue
        seen.add(resolved)
        major = java_major_version(str(resolved))
        if major is not None and major >= MINIMUM_JAVA_MAJOR:
            return str(resolved)

    discovered = which("java")
    if discovered:
        major = java_major_version(discovered)
        if major is not None and major >= MINIMUM_JAVA_MAJOR:
            return discovered

    raise ValueError(
        f"No Java {MINIMUM_JAVA_MAJOR}+ runtime was found. "
        "Set JAVA_HOME to a compatible JDK before running Baobab CLI build or backup flows."
    )


def java_major_version(java_executable: str) -> int | None:
    completed = subprocess.run(
        [java_executable, "-version"],
        text=True,
        capture_output=True,
        check=False,
        shell=False,
    )
    output = (completed.stderr or completed.stdout).strip().splitlines()
    if completed.returncode != 0 or not output:
        return None
    first_line = output[0]
    if '"' not in first_line:
        return None
    version = first_line.split('"')[1]
    if version.startswith("1."):
        return int(version.split(".")[1])
    return int(version.split(".")[0])


def java_executable_name() -> str:
    return "java.exe" if os.name == "nt" else "java"
