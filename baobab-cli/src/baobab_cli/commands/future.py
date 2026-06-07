import typer
from rich.console import Console

app = typer.Typer(help="Preview future Baobab CLI commands.")
console = Console()


@app.callback(invoke_without_command=True)
def future_commands() -> None:
    console.print(
        "\n".join(
            [
                "Planned commands:",
                "- baobab app enable",
                "- baobab app disable",
                "- baobab migrate run",
                "- baobab logs tail",
                "- baobab desk open",
                "- baobab shell",
            ]
        )
    )
