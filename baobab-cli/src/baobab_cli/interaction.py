"""Questions that still work in scripts and CI: without a terminal, use the default or say what to pass."""
import os
import sys

import typer

_UNSET = object()


def interactive() -> bool:
    if sys.stdin is None or not sys.stdin.isatty():
        return False
    # Windows reports NUL as a terminal; only a real console accepts a console mode query.
    return os.name != "nt" or _is_windows_console()


def _is_windows_console() -> bool:
    import ctypes
    import msvcrt
    try:
        handle = msvcrt.get_osfhandle(sys.stdin.fileno())
        return bool(ctypes.windll.kernel32.GetConsoleMode(handle, ctypes.byref(ctypes.c_ulong())))
    except (OSError, ValueError, AttributeError):
        return False


def confirm(question: str, default: bool = False) -> bool:
    """Ask yes or no; without a terminal the answer is the default, so destructive questions decline."""
    return typer.confirm(question, default=default) if interactive() else default


def prompt(question: str, default=_UNSET, option: str | None = None, **options):
    """Ask for a value; without a terminal use the default, or stop and say which option supplies it."""
    if interactive():
        return typer.prompt(question, **options) if default is _UNSET else typer.prompt(question, default=default, **options)
    if default is not _UNSET:
        return default
    from baobab_cli.errors import fail
    raise fail(f'{question} is required. No terminal is attached, so pass {option or "it as an option"}.')
