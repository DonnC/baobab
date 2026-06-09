import typer
from rich.console import Console
from rich.table import Table

from baobab_cli.services.app_manifest import discover_apps
from baobab_cli.services.app_scaffold import scaffold_app
from baobab_cli.services.workspace import resolve_workspace

app = typer.Typer(help="Manage Baobab apps in the current workspace.")
console = Console()


@app.command("list")
def list_apps() -> None:
    workspace = resolve_workspace()
    manifests = discover_apps(workspace)

    table = Table(title="Baobab Apps")
    table.add_column("App")
    table.add_column("Artifact")
    table.add_column("Version")
    table.add_column("Enabled")

    for manifest in manifests:
        table.add_row(
            manifest.app_name,
            manifest.artifact_id,
            manifest.version,
            "yes" if manifest.enabled else "no",
        )

    console.print(table)


@app.command("create")
def create_app(name: str, label: str | None = None) -> None:
    workspace = resolve_workspace()
    try:
        scaffolded = scaffold_app(workspace, name=name, label=label)
    except ValueError as error:
        raise typer.BadParameter(str(error)) from error

    console.print(
        "[green]Scaffolded app[/green] "
        f"{scaffolded.artifact_id} at {scaffolded.module_dir}"
    )
    console.print(
        f"Package: {scaffolded.package_name}\n"
        f"Next step: add metadata under "
        f"{scaffolded.module_dir / 'src/main/resources/baobab/metadata'}"
    )


@app.command("install")
def install_app(source: str) -> None:
    console.print(
        f"[yellow]TODO:[/yellow] app install from '{source}' is planned after local app creation is finalized."
    )


@app.command("delete")
def delete_app(name: str, force: bool = False) -> None:
    console.print(
        f"[yellow]TODO:[/yellow] guarded app deletion for '{name}' (force={force}) will be added next."
    )
