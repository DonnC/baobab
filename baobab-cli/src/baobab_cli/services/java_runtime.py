from __future__ import annotations

import os
import re
import subprocess
import sys
from pathlib import Path
from shutil import which


# The server is compiled for Java 25. Apps and the SDKs still compile for 17.
MINIMUM_JAVA_MAJOR = 25


def resolve_java() -> str:
    candidates: list[Path] = []
    # Optional workspace-local JDK; never modifies system-wide JAVA_HOME.
    workspace_root = Path(__file__).resolve().parents[4]
    candidates.extend(sorted((workspace_root / ".tools" / "jdk").glob(f"*/bin/{java_executable_name()}"), reverse=True))

    for env_name in ("JAVA_HOME", "JDK_HOME"):
        env_value = os.getenv(env_name)
        if env_value:
            candidates.append(Path(env_value.strip().strip('"')) / "bin" / java_executable_name())

    if os.name == "nt":
        candidates.extend(
            [
                Path(r"C:\Program Files\Common Files\Oracle\Java\javapath\java.exe"),
            ]
        )
        where_java = subprocess.run(
            ["where.exe", "java"],
            text=True, encoding="utf-8", errors="replace",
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
        # SDKMAN keeps every installed version, so a shell still on an older one can build and run Baobab.
        sdkman = Path(os.getenv("SDKMAN_DIR") or Path.home() / ".sdkman") / "candidates/java"
        candidates.extend(sorted(sdkman.glob("[0-9]*/bin/java"), key=sdkman_version))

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
        "Install JDK 25 (with SDKMAN: `sdk env install` in the clone), or set JAVA_HOME to one."
    )


def sdkman_version(java: Path) -> list[int]:
    """Sorts SDKMAN's version folders, such as 25.0.5.0+8-tem, oldest first: the nearest supported version wins."""
    return [int(part) for part in re.findall(r"\d+", java.parts[-3])]


def java_major_version(java_executable: str) -> int | None:
    completed = subprocess.run(
        [java_executable, "-version"],
        text=True, encoding="utf-8", errors="replace",
        capture_output=True,
        check=False,
        shell=False,
    )
    output = (completed.stderr or completed.stdout).strip().splitlines()
    if completed.returncode != 0 or not output:
        return None
    first_line = next((line.strip() for line in output
                       if line.strip().startswith(('openjdk version "', 'java version "'))), '')
    if not first_line:
        return None
    version = first_line.split('"')[1]
    if version.startswith("1."):
        return int(version.split(".")[1])
    return int(version.split(".")[0])


def java_executable_name() -> str:
    return "java.exe" if os.name == "nt" else "java"


def workspace_java_args(workspace_root: Path) -> list[str]:
    """Keep Windows selector sockets in a normal, workspace-local directory."""
    if sys.platform != "win32":
        return []
    ipc_dir = workspace_root.resolve() / ".baobab" / "ipc"
    ipc_dir.mkdir(parents=True, exist_ok=True)
    return [f"-Djdk.net.unixdomain.tmpdir={ipc_dir.as_posix()}"]
