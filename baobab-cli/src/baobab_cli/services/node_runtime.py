from __future__ import annotations

import os
import subprocess
from pathlib import Path
from shutil import which


def npm_executable_name() -> str:
    return "npm.cmd" if os.name == "nt" else "npm"


def resolve_npm() -> str:
    discovered = which(npm_executable_name()) or which("npm")
    if discovered:
        return discovered
    raise ValueError("npm was not found on PATH. Install Node.js and npm before running Baobab setup.")


def run_npm(
    args: list[str],
    *,
    cwd: Path,
) -> None:
    command = [resolve_npm(), *args]
    completed = subprocess.run(
        command,
        cwd=cwd,
        text=True, encoding="utf-8", errors="replace",
        capture_output=True,
        check=False,
        shell=False,
    )
    if completed.returncode != 0:
        raise ValueError(
            "npm command failed.\n"
            f"command: {' '.join(command)}\n"
            f"stdout:\n{completed.stdout}\n"
            f"stderr:\n{completed.stderr}"
        )
