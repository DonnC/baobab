from __future__ import annotations

import os
import subprocess
import sys
from pathlib import Path
from shutil import which


MINIMUM_JAVA_MAJOR = 17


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
                Path(r"C:\Program Files\Java\jdk-17.0.3.1\bin\java.exe"),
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
