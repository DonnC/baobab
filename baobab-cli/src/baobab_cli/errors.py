"""How commands report a failure: the message as written, no usage box, exit status 1."""
import typer
from rich.console import Console

_stderr = Console(stderr=True, soft_wrap=True)


def fail(error: BaseException | str) -> typer.Exit:
    """Print the error and return the exit to raise: `raise fail(error) from error`."""
    _stderr.print("[red]Error:[/red]", str(error), markup=True, highlight=False)
    return typer.Exit(1)
