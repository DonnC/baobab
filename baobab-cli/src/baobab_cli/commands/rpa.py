"""Standalone projects and authenticated management; neither requires a Java wrapper app."""
import json
import os
import sys
from contextlib import contextmanager
from pathlib import Path
from urllib.error import HTTPError, URLError
import typer
from baobab_cli.errors import fail
from baobab_cli.services.external_rpa_scaffold import scaffold_external
from baobab_cli.services.rpa_scaffold import sdk_sources

app = typer.Typer(help="Create standalone RPA projects and connect/manage them through Baobab.")

URL = typer.Option("http://127.0.0.1:8080", help="Baobab address: HTTPS, or loopback HTTP for testing.")
TENANT = typer.Option("default", help="Tenant the run belongs to.")
TOKEN_ENV = typer.Option("BAOBAB_TOKEN", help="Environment variable holding an authorized access token.")


def sdk():
    sys.path.insert(0, str(sdk_sources().parent))
    from baobab_rpa import Client, Workflow
    return Client, Workflow


def manager(url, tenant, token_env):
    token = os.environ.get(token_env)
    if not token:
        raise fail(f"Set {token_env} to an authorized token; credentials are never written into the project")
    return sdk()[0](url, tenant, token)


def server_message(error: HTTPError) -> str:
    """The server's own message, never the raw body: it may echo request data."""
    try:
        body = json.loads(error.read(65536) or b"{}")
    except (ValueError, OSError):
        body = {}
    message = body.get("message") if isinstance(body, dict) else None
    code = body.get("code") if isinstance(body, dict) else None
    detail = f"{code}: {message}" if code and message else message or error.reason
    return f"Baobab refused the request ({error.code}): {detail}"


@contextmanager
def management_errors():
    try:
        yield
    except HTTPError as error:
        raise fail(server_message(error)) from None
    except URLError as error:
        raise fail(f"Cannot reach Baobab: {error.reason}") from None
    except (ValueError, KeyError, OSError) as error:
        raise fail(str(error)) from None


def parse_json(value: str, option: str) -> dict:
    try:
        parsed = json.loads(value)
    except ValueError:
        raise fail(f"{option} must be a JSON object") from None
    if not isinstance(parsed, dict):
        raise fail(f"{option} must be a JSON object")
    return parsed


@app.command("create")
def create(name: str = typer.Option(...), directory: Path = typer.Option(...),
           language: str = typer.Option(..., help="python or java"), package: str = typer.Option("com.example.bot")):
    """Create a standalone bot project that connects to Baobab without being an installed app."""
    try:
        result = scaffold_external(directory, name, language, package)
    except ValueError as error:
        raise fail(str(error)) from error
    typer.echo(f"Standalone {language} RPA project: {result}. Not installed as a Baobab app.")


@app.command("register")
def register(descriptor: Path, principal: str = typer.Option(..., help="The user the worker signs in as."),
             runtime: str = typer.Option("python", help="python, java or external"),
             url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Publish a bot's workflow and allow one worker identity to run it. Needs an operator token."""
    if runtime not in {"python", "java", "external"}:
        raise fail("Runtime must be python, java or external")
    with management_errors():
        workflow = sdk()[1].load(descriptor)
        manager(url, tenant, token_env).register(workflow, principal, runtime=runtime)
    typer.echo(f"Registered {workflow.name} / {workflow.version} for {principal} in {tenant}")


def parse_reference(value: str | None) -> tuple[str, str] | None:
    if value is None:
        return None
    document_type, separator, name = value.partition("/")
    if not separator or not document_type or not name:
        raise fail("--reference must be DocumentType/name, for example Invoice/INV-001")
    return document_type, name


def bot_identity(target: str) -> tuple[str, str | None]:
    """A descriptor file, or a bot name with an optional @version."""
    path = Path(target)
    if path.is_file():
        config = json.loads(path.read_text(encoding="utf-8"))
        return config.get("name", config.get("app_id")), config["version"]
    name, _, version = target.partition("@")
    return name, version or None


@app.command("start")
def start(descriptor: str = typer.Argument(..., help="The bot: its rpa.json, or its name with an optional @version (latest otherwise)."), key: str = typer.Option(..., help="Business key; the same key returns the same run."),
          inputs: str = typer.Option("{}", help="Run input as a JSON object."),
          reference: str = typer.Option(None, help="The document the run works on, as DocumentType/name. You must be able to edit it."),
          parent: str = typer.Option(None, help="The run that starts this one, for a sub-process or one item of a batch."),
          url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Start a run of the workflow in the descriptor."""
    values = parse_json(inputs, "--inputs")
    document = parse_reference(reference)
    with management_errors():
        bot, version = bot_identity(descriptor)
        result = manager(url, tenant, token_env).start(bot, version, key, values, reference=document, parent_run=parent)
    typer.echo(json.dumps(result, indent=2))


@app.command("bots")
def bots(search: str = typer.Option(None, help="Any part of a bot's name, title, description or app."),
         document: str = typer.Option(None, help="Only bots that work on this document type."),
         url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Find bots, native or external, across every app."""
    with management_errors():
        found = manager(url, tenant, token_env).bots(search=search, document=document)
    rows = [{key: bot.get(key) for key in ("name", "version", "title", "app", "runtime", "documents", "triggers")} for bot in found]
    typer.echo(json.dumps(rows, indent=2))


@app.command("list")
def list_runs(reference: str = typer.Option(None, help="Only runs about this document, as DocumentType/name."),
              parent: str = typer.Option(None, help="Only runs started by this run."),
              state: str = typer.Option(None, help="Only runs in this state, such as PAUSED or COMPLETED."),
              bot: str = typer.Option(None, "--bot", help="Only runs of this workflow."),
              limit: int = typer.Option(50, min=1, max=200),
              url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """List runs, newest first."""
    document = parse_reference(reference)
    with management_errors():
        result = manager(url, tenant, token_env).runs(reference=document, parent_run=parent, state=state, workflow=bot, limit=limit)
    typer.echo(json.dumps(result, indent=2))


@app.command("status")
def status(run_id: str, url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Show a run: state, current step, revision, data and outputs."""
    with management_errors():
        result = manager(url, tenant, token_env).get_run(run_id)
    typer.echo(json.dumps(result, indent=2))


@app.command("control")
def control(run_id: str, action: str = typer.Argument(..., help="pause, resume or stop"),
            url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Pause, resume or stop a run. Pause and stop take effect at the bot's next safe point."""
    commands = {"pause": "PAUSE", "resume": "RUN", "stop": "STOP"}
    if action not in commands:
        raise fail("Action must be pause, resume or stop")
    with management_errors():
        result = manager(url, tenant, token_env).control(run_id, commands[action])
    typer.echo(json.dumps(dict(id=result["id"], state=result["state"], node=result["node"]), indent=2))


@app.command("reconcile")
def reconcile(run_id: str, evidence: str = typer.Option(..., help="What you checked in the target system."),
              effect: str = typer.Option(None, help="The step's outcome code, when you confirmed its effect happened."),
              no_effect: bool = typer.Option(False, "--no-effect", help="You confirmed the step changed nothing; it may run again."),
              output: str = typer.Option("{}", help="With --effect: the verified output as a JSON object."),
              url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Settle a run whose step may or may not have had its effect. Pass exactly one of --effect or --no-effect."""
    if bool(effect) == no_effect:
        raise fail("Pass exactly one of --effect CODE or --no-effect")
    verified = parse_json(output, "--output")
    with management_errors():
        result = manager(url, tenant, token_env).reconcile(run_id, evidence, outcome=effect, output=verified)
    typer.echo(json.dumps(dict(id=result["id"], state=result["state"], node=result["node"]), indent=2))


@app.command("data")
def data(run_id: str, revision: int = typer.Option(..., help="The revision you last read with `rpa status`."),
         values: str = typer.Option(..., "--data", help="The run's new data as a JSON object (replaces it)."),
         url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Replace a paused, waiting or blocked run's data. Refused if the run changed since you read it."""
    payload = parse_json(values, "--data")
    with management_errors():
        result = manager(url, tenant, token_env).update_data(run_id, revision, payload)
    typer.echo(json.dumps(dict(id=result["id"], state=result["state"], revision=result["revision"]), indent=2))
