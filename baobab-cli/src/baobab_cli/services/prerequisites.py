from __future__ import annotations

import os
from pathlib import Path
from shutil import which
import subprocess

from baobab_cli.services.java_runtime import resolve_java
from baobab_cli.services.node_runtime import resolve_npm
from baobab_cli.services.workspace import Workspace


def resolve_node() -> str:
    node = which("node")
    if not node:
        raise ValueError("Node.js was not found. Install Node 20.19+, 22.12+, or a supported newer LTS.")
    return node


def node_supported(major: int, minor: int, patch: int) -> bool:
    """Node 20.19+, 22.12+, or any newer even-numbered (LTS line) release, which the Desk is tested on."""
    return ((major == 20 and (minor, patch) >= (19, 0)) or
            (major == 22 and (minor, patch) >= (12, 0)) or
            (major >= 24 and major % 2 == 0))


def check_prerequisites(workspace: Workspace) -> None:
    java = Path(resolve_java()).resolve()
    compiler = java.with_name("javac.exe" if os.name == "nt" else "javac")
    if not compiler.exists():
        raise ValueError(f"A Java runtime is present but a JDK compiler is missing beside {java}. Set JAVA_HOME to JDK 17+.")
    completed = subprocess.run([resolve_node(), "--version"], capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
    try:
        major, minor, patch = map(int, completed.stdout.strip().lstrip("v").split(".")[:3])
    except ValueError as error:
        raise ValueError("Cannot determine the Node.js version.") from error
    if completed.returncode or not node_supported(major, minor, patch):
        raise ValueError(f"Desk needs Node 20.19+, 22.12+ or a newer even-numbered release; found {completed.stdout.strip()}.")
    resolve_npm()
    if not workspace.maven_wrapper.exists():
        raise ValueError(f"Maven wrapper is missing: {workspace.maven_wrapper}")
