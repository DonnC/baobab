from __future__ import annotations

import os
import sys
from pathlib import Path

MINIMUM_PYTHON = (3, 10)


def local_venv_python() -> Path:
    return Path(__file__).resolve().parent / ".venv" / ("Scripts/python.exe" if os.name == "nt" else "bin/python")


def ensure_local_venv_python() -> None:
    venv_python = local_venv_python()
    if not venv_python.exists():
        return
    current_python = Path(sys.executable).resolve()
    target_python = venv_python.resolve()
    if current_python != target_python:
        os.execv(str(target_python), [str(target_python), __file__, *sys.argv[1:]])


def ensure_supported_python() -> None:
    if sys.version_info < MINIMUM_PYTHON:
        version = ".".join(str(part) for part in sys.version_info[:3])
        required = ".".join(str(part) for part in MINIMUM_PYTHON)
        raise SystemExit(
            f"Baobab CLI requires Python {required}+; active interpreter is {version}. "
            f"Rebuild {local_venv_python().parent.parent} with Python {required}+."
        )


def main() -> None:
    ensure_local_venv_python()
    ensure_supported_python()
    src_dir = Path(__file__).resolve().parent / "src"
    sys.path.insert(0, str(src_dir))
    from baobab_cli.main import run

    run()


if __name__ == "__main__":
    main()
