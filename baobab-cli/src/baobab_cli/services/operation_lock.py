"""OS-released workspace operation lock: prevents simultaneous setup/start/stop."""
from contextlib import contextmanager
import os

from baobab_cli.services.workspace import Workspace


@contextmanager
def workspace_operation(workspace: Workspace):
    path = workspace.state_dir / "local-operation.lock"
    with path.open("a+b") as lock:
        lock.seek(0, os.SEEK_END)
        if lock.tell() == 0:
            lock.write(b"0")
            lock.flush()
        lock.seek(0)
        try:
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as error:
            raise ValueError("Another Baobab setup/start/stop operation is running. Wait for it to finish.") from error
        try:
            yield
        finally:
            lock.seek(0)
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(lock.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                import fcntl
                fcntl.flock(lock, fcntl.LOCK_UN)


_WINDOWS_LOCK_BYTE = 4096


@contextmanager
def dev_watcher_lock(workspace: Workspace):
    """Held for a whole `baobab dev` session, so a second watcher cannot fight the first over the backend.

    The OS releases it when the watcher exits, however it exits.
    """
    path = workspace.state_dir / "dev-watcher.lock"
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("a+") as lock:
        try:
            if os.name == "nt":
                import msvcrt
                # Lock a byte past the process id, which Windows would otherwise refuse to let anyone read.
                lock.seek(_WINDOWS_LOCK_BYTE)
                msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as error:
            lock.seek(0)
            holder = lock.read().strip()
            raise ValueError("`baobab dev` is already watching this workspace"
                             + (f" (process {holder})" if holder else "")
                             + ". Use that one, or stop it first.") from error
        lock.seek(0)
        lock.truncate()
        lock.write(str(os.getpid()))
        lock.flush()
        try:
            yield
        finally:
            if os.name == "nt":
                import msvcrt
                lock.seek(_WINDOWS_LOCK_BYTE)
                msvcrt.locking(lock.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                import fcntl
                fcntl.flock(lock, fcntl.LOCK_UN)
