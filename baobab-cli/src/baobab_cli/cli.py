import typer
from importlib.metadata import version

from baobab_cli.commands import app as app_commands
from baobab_cli.commands import backup as backup_commands
from baobab_cli.commands import doctor as doctor_commands
from baobab_cli.commands import setup as setup_commands
from baobab_cli.commands import local as local_commands
from baobab_cli.commands import test as test_commands
from baobab_cli.commands import portal as portal_commands
from baobab_cli.commands import release as release_commands
from baobab_cli.commands import runtime as runtime_commands
from baobab_cli.commands import site as site_commands
from baobab_cli.commands import rpa as rpa_commands
from baobab_cli.commands import auth as auth_commands
from baobab_cli.commands import data_import as import_commands
from baobab_cli.commands import notify as notify_commands
from baobab_cli.commands import document as document_commands

app = typer.Typer(help="Develop in a Baobab clone (up, down, setup) or operate a packaged runtime (start, stop, restart).")

def show_version(value: bool):
    if value:
        import sys
        typer.echo(f'baobab-cli {version("baobab-cli")} | Python {sys.version.split()[0]} | {sys.executable}')
        raise typer.Exit()

@app.callback()
def options(version_flag: bool = typer.Option(False, '--version', callback=show_version, is_eager=True)):
    """Develop in a Baobab clone (up, down, setup) or operate a packaged runtime (start, stop, restart)."""

local_commands.register(app)
setup_commands.register(app)
runtime_commands.register(app)
app.add_typer(app_commands.app, name="app")
app.add_typer(backup_commands.app, name="backup")
app.add_typer(doctor_commands.app, name="doctor")
app.add_typer(portal_commands.app, name="portal")
app.add_typer(test_commands.app, name="test")
app.add_typer(release_commands.app, name="release")
app.add_typer(site_commands.app, name="site")
app.add_typer(rpa_commands.app, name="rpa")

app.add_typer(import_commands.app, name="import")
app.add_typer(notify_commands.app, name="notify")
app.add_typer(document_commands.app, name="document")

app.add_typer(auth_commands.app, name="auth")
