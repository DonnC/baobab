"""Repository entry point: python baobab.py [up|down|status|...]. Also installs the `baobab` command."""
from __future__ import annotations

import hashlib
import os
import shutil
from pathlib import Path
import subprocess
import sys
import venv

# Runs the CLI of the Baobab clone enclosing the current directory, so one command serves every clone.
# Outside a clone it hands over to a packaged runtime CLI, so server commands keep working.
LAUNCHER = '''"""Baobab command launcher, installed by baobab.py. Re-run `python baobab.py` in a clone to refresh it."""
import os
from pathlib import Path
import subprocess
import sys

here = Path.cwd().resolve()
for directory in (here, *here.parents):
    if (directory / "baobab.py").is_file() and (directory / "baobab-cli").is_dir() and (directory / "baobab-core").is_dir():
        sys.exit(subprocess.call([sys.executable, str(directory / "baobab.py"), *sys.argv[1:]]))
self = Path(sys.argv[0]).resolve()
for candidate in ("/usr/local/bin/baobab", "/opt/baobab-cli/venv/bin/baobab"):
    if os.name != "nt" and Path(candidate).is_file() and Path(candidate).resolve() != self:
        os.execv(candidate, [candidate, *sys.argv[1:]])
sys.exit("Not inside a Baobab clone. Change to your Baobab folder (or an app folder inside it) and try again.")
'''


def install_command() -> None:
    """Put a `baobab` launcher on the user's PATH. Never fails the actual command."""
    try:
        if os.name == 'nt':
            bin_dir = Path(os.environ.get('LOCALAPPDATA', Path.home() / 'AppData/Local')) / 'Microsoft/WindowsApps'
            script = Path(os.environ.get('LOCALAPPDATA', Path.home() / 'AppData/Local')) / 'baobab/launcher.py'
            files = {script: LAUNCHER, bin_dir / 'baobab.cmd': f'@"{sys.executable}" "{script}" %*\n'}
        else:
            bin_dir = Path.home() / '.local/bin'
            script = bin_dir / 'baobab'
            files = {script: f'#!{sys.executable}\n' + LAUNCHER}
        if not bin_dir.is_dir() and os.name == 'nt': return
        changed = [path for path, content in files.items() if not path.is_file() or path.read_text(encoding='utf-8') != content]
        for path in changed:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(files[path], encoding='utf-8')
        if os.name != 'nt': script.chmod(0o755)
        if changed:
            on_path = any(Path(entry).resolve() == bin_dir.resolve() for entry in os.environ.get('PATH', '').split(os.pathsep) if entry)
            print(f'Installed the `baobab` command in {bin_dir}. From any folder in this clone, run: baobab up', flush=True)
            if not on_path:
                print(f'Add {bin_dir} to your PATH to use it (for example: export PATH="$HOME/.local/bin:$PATH").', flush=True)
    except Exception as error:  # The launcher is a convenience; never block the requested command.
        print(f'Skipped installing the `baobab` command ({error}); `python baobab.py` still works.', file=sys.stderr)


def main() -> int:
    root = Path(__file__).resolve().parent
    cli = root / "baobab-cli"
    environment = cli / ".venv"
    interpreter = environment / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    if sys.version_info < (3, 10):
        if interpreter.exists() and Path(sys.executable).resolve() != interpreter.resolve():
            return subprocess.call([str(interpreter), str(root / "baobab.py"), *sys.argv[1:]], cwd=root)
        newer = [name for name in (f"python3.{minor}" for minor in range(20, 9, -1)) if shutil.which(name)]
        hint = f" Try: {newer[0]} baobab.py {' '.join(sys.argv[1:])}".rstrip() if newer else " Install Python 3.10 or newer."
        print(f"Baobab requires Python 3.10 or newer; this is {sys.version.split()[0]}.{hint}", file=sys.stderr)
        return 1
    digest = hashlib.sha256((cli / "pyproject.toml").read_bytes()).hexdigest()
    stamp = environment / ".baobab-bootstrap"
    try:
        if not interpreter.exists():
            print("Creating the workspace-local Python environment...", flush=True)
            try:
                # Symlink like `python -m venv` does: a copied interpreter from a relocatable build
                # (uv, pyenv, python-build-standalone) cannot find its standard library.
                venv.EnvBuilder(with_pip=True, symlinks=os.name != "nt").create(environment)
            except BaseException:
                shutil.rmtree(environment, ignore_errors=True)  # Never leave a half-built environment behind.
                raise
        if not stamp.exists() or stamp.read_text(encoding="utf-8") != digest:
            print("Installing Baobab CLI dependencies...", flush=True)
            subprocess.run([str(interpreter), "-m", "pip", "install", "-e", str(cli)], check=True)
            stamp.write_text(digest, encoding="utf-8")
        if os.environ.get("BAOBAB_NO_COMMAND") != "1":
            install_command()
        # Keep the caller's folder inside the clone so relative paths (app install ./my-app) resolve as typed.
        here = Path.cwd().resolve()
        cwd = here if root in (here, *here.parents) else root
        return subprocess.call([str(interpreter), str(cli / "baobab.py"), *(sys.argv[1:] or ["up"])], cwd=cwd)
    except (OSError, subprocess.CalledProcessError) as error:
        print(f"Baobab bootstrap failed: {error}. Check Python venv/pip and network access.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
