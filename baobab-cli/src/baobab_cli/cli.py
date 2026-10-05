import typer
from importlib.metadata import version

from baobab_cli.commands import app as app_commands
from baobab_cli.commands import backup as backup_commands
from baobab_cli.commands import doctor as doctor_commands
from baobab_cli.commands import engine as engine_commands
from baobab_cli.commands import future as future_commands
from baobab_cli.commands import setup as setup_commands
from baobab_cli.commands import local as local_commands
from baobab_cli.commands import test as test_commands
from baobab_cli.commands import portal as portal_commands
from baobab_cli.commands import release as release_commands
from baobab_cli.commands import runtime as runtime_commands

app = typer.Typer(help="Operate a Baobab workspace and local engine.")

def show_version(value: bool):
    if value:
        import sys
        typer.echo(f'baobab-cli {version("baobab-cli")} | Python {sys.version.split()[0]} | {sys.executable}')
        raise typer.Exit()

@app.callback()
def options(version_flag: bool = typer.Option(False, '--version', callback=show_version, is_eager=True)):
    """Operate the current Baobab workspace or installed runtime."""

app.add_typer(app_commands.app, name="app")
app.add_typer(backup_commands.app, name="backup")
app.add_typer(engine_commands.app, name="engine")
app.add_typer(doctor_commands.app, name="doctor")
app.add_typer(future_commands.app, name="future")
app.add_typer(setup_commands.app, name="setup")
local_commands.register(app)
runtime_commands.register(app)
app.add_typer(test_commands.app, name="test")
app.add_typer(portal_commands.app, name="portal")
app.add_typer(release_commands.app, name="release")
