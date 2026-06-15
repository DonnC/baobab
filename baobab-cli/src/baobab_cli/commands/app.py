from pathlib import Path

import typer
from rich.console import Console
from rich.table import Table

from baobab_cli.services.app_manifest import discover_apps
from baobab_cli.services.app_install import install_app_from_path, package_app, uninstall_app
from baobab_cli.services.app_scaffold import package_segment, scaffold_app, slugify
from baobab_cli.commands.backup import build_database_config
from baobab_cli.services.backup_service import backup_snapshot
from baobab_cli.services.workspace import resolve_workspace

app = typer.Typer(help="Manage Baobab apps in the current workspace.")
console = Console()


@app.command("list")
def list_apps() -> None:
    workspace = resolve_workspace()
    manifests = discover_apps(workspace)

    table = Table(title="Baobab Apps")
    table.add_column("App")
    table.add_column("Label")
    table.add_column("Artifact")
    table.add_column("Version")
    table.add_column("Enabled")

    for manifest in manifests:
        table.add_row(
            manifest.app_name,
            manifest.app_label,
            manifest.artifact_id,
            manifest.version,
            "yes" if manifest.enabled else "no",
        )

    console.print(table)


@app.command("create")
def create_app(
    name: str | None = None,
    description: str | None = None,
    module_path: str | None = None,
    notes: str | None = None,
    label: str | None = None,
) -> None:
    workspace = resolve_workspace()
    name = name or typer.prompt("App name")
    description = description or typer.prompt("App description")
    default_module_path = "com.baobab." + package_segment(slugify(name))
    module_path = module_path or typer.prompt("Java dotted module path", default=default_module_path)
    notes = notes if notes is not None else typer.prompt("General notes", default="", show_default=False)
    label = label if label is not None else typer.prompt("App label", default=name)
    try:
        scaffolded = scaffold_app(
            workspace,
            name=name,
            description=description,
            module_path=module_path,
            notes=notes,
            label=label,
        )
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
    workspace = resolve_workspace()
    installed = install_app_from_path(workspace, source)
    console.print(
        "[green]Installed app[/green]\n"
        f"App: {installed.app_id}\n"
        f"Artifact: {installed.artifact_id}\n"
        f"Location: {installed.module_dir}"
    )


@app.command("package")
def package_app_command(name: str, output: str | None = None) -> None:
    workspace = resolve_workspace()
    packaged = package_app(workspace, name, Path(output).expanduser() if output else None)
    console.print(
        "[green]Packaged app[/green]\n"
        f"App: {packaged.app_id}\n"
        f"Artifact: {packaged.artifact_id}\n"
        f"Archive: {packaged.output_file}"
    )


@app.command("delete")
def delete_app(name: str, force: bool = False) -> None:
    workspace = resolve_workspace()
    db_config = build_database_config(workspace, None, None, None)
    backup = backup_snapshot(workspace, db_config)
    manifest = uninstall_app(workspace, name)
    console.print(
        "[yellow]Uninstalled app[/yellow]\n"
        f"App: {manifest.app_id}\n"
        f"Backup: {backup.output_file}\n"
        f"Mode: soft uninstall (files retained, install state disabled)"
    )
