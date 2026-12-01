"""Standalone projects and authenticated management; neither requires a Java wrapper app."""
import json
import os
import sys
from pathlib import Path
import typer
from baobab_cli.errors import fail
from baobab_cli.services.external_rpa_scaffold import scaffold_external
from baobab_cli.services.rpa_scaffold import sdk_sources

app = typer.Typer(help="Create standalone RPA projects and connect/manage them through Baobab.")


def sdk():
    sys.path.insert(0,str(sdk_sources().parent))
    from baobab_rpa import Client, Workflow
    return Client, Workflow


def manager(url, tenant, token_env):
    token=os.environ.get(token_env)
    if not token: raise fail(f"Set {token_env} to an authorized token; credentials are never written into the project")
    return sdk()[0](url,tenant,token)


@app.command("create")
def create(name: str = typer.Option(...), directory: Path = typer.Option(...),
           language: str = typer.Option(...), package: str = typer.Option("com.example.bot")):
    try:
        result=scaffold_external(directory,name,language,package)
    except ValueError as error: raise fail(str(error)) from error
    typer.echo(f"Standalone {language} RPA project: {result}. Not installed as a Baobab app.")


@app.command("register")
def register(descriptor: Path, principal: str = typer.Option(...), runtime: str = typer.Option("python"),
             url: str = typer.Option("http://127.0.0.1:8080"), tenant: str = typer.Option("default"),
             token_env: str = typer.Option("BAOBAB_TOKEN")):
    try:
        if runtime not in {"python","java","external"}: raise ValueError("Runtime must be python, java or external")
        workflow=sdk()[1].load(descriptor)
        manager(url,tenant,token_env).register(workflow,principal,runtime=runtime)
        typer.echo(f"Registered {workflow.name} / {workflow.version} for {principal} in {tenant}")
    except (ValueError,OSError) as error: raise fail(str(error)) from error


@app.command("start")
def start(descriptor: Path, key: str = typer.Option(...), inputs: str = typer.Option("{}"),
          url: str = typer.Option("http://127.0.0.1:8080"), tenant: str = typer.Option("default"),
          token_env: str = typer.Option("BAOBAB_TOKEN")):
    config=json.loads(descriptor.read_text(encoding="utf-8"))
    result=manager(url,tenant,token_env).start(config.get("name",config.get("app_id")),config["version"],key,json.loads(inputs))
    typer.echo(json.dumps(result,indent=2))


@app.command("status")
def status(run_id: str, url: str = typer.Option("http://127.0.0.1:8080"), tenant: str = typer.Option("default"),
           token_env: str = typer.Option("BAOBAB_TOKEN")):
    typer.echo(json.dumps(manager(url,tenant,token_env).get_run(run_id),indent=2))


@app.command("control")
def control(run_id: str, action: str, url: str = typer.Option("http://127.0.0.1:8080"),
            tenant: str = typer.Option("default"), token_env: str = typer.Option("BAOBAB_TOKEN")):
    commands={"pause":"PAUSE","resume":"RUN","stop":"STOP"}
    if action not in commands: raise fail("Action must be pause, resume or stop")
    result=manager(url,tenant,token_env).control(run_id,commands[action])
    typer.echo(json.dumps(dict(id=result["id"],state=result["state"],node=result["node"]),indent=2))
