"""Repository entry point: python baobab.py [up|down|status|...]."""
from __future__ import annotations

import hashlib
import os
from pathlib import Path
import subprocess
import sys
import venv


def main() -> int:
    root = Path(__file__).resolve().parent
    cli = root / "baobab-cli"
    environment = cli / ".venv"
    interpreter = environment / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    if sys.version_info < (3, 10):
        if interpreter.exists() and Path(sys.executable).resolve() != interpreter.resolve():
            return subprocess.call([str(interpreter), str(root / "baobab.py"), *sys.argv[1:]], cwd=root)
        print("Baobab requires Python 3.10 or newer.", file=sys.stderr)
        return 1
    digest = hashlib.sha256((cli / "pyproject.toml").read_bytes()).hexdigest()
    stamp = environment / ".baobab-bootstrap"
    try:
        if not interpreter.exists():
            print("Creating the workspace-local Python environment...", flush=True)
            venv.EnvBuilder(with_pip=True).create(environment)
        if not stamp.exists() or stamp.read_text(encoding="utf-8") != digest:
            print("Installing Baobab CLI dependencies...", flush=True)
            subprocess.run([str(interpreter), "-m", "pip", "install", "-e", str(cli)], check=True)
            stamp.write_text(digest, encoding="utf-8")
        return subprocess.call([str(interpreter), str(cli / "baobab.py"), *(sys.argv[1:] or ["up"])], cwd=root)
    except (OSError, subprocess.CalledProcessError) as error:
        print(f"Baobab bootstrap failed: {error}. Check Python venv/pip and network access.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
