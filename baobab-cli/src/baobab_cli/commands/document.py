"""Form layouts through the same API as the form builder."""
import json
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import quote

import typer

from baobab_cli.commands.data_import import request as api_request
from baobab_cli.commands.rpa import TENANT, TOKEN_ENV, URL, management_errors
from baobab_cli.errors import fail

app = typer.Typer(help="Apply and export the form layouts of documents, and compare them with the database.")


def request(url, tenant, token_env, document, data=None, check=False):
    path = "/" + quote(document, safe="") + "/authoring" + ("?check=true" if check else "")
    body = None if data is None else json.dumps(data).encode()
    return api_request(url, tenant, token_env, path, body, api="/api/core/document", method="PUT" if body else None)


def require_app(url, tenant, token_env, layout):
    """A new document is written into its app, so the app has to be there."""
    apps = [item.get("appId") for item in api_request(url, tenant, token_env, "/apps", api="/api/system")]
    module = layout.get("module")
    if module != "core" and module not in apps:
        raise fail(f"There is no app {module!r}. Set \"module\" to one of: {', '.join(sorted(filter(None, apps)))}")


def read_layout(file: Path) -> dict:
    if not file.is_file():
        raise fail(f"There is no file {file}")
    try:
        layout = json.loads(file.read_text(encoding="utf-8"))
    except ValueError as error:
        raise fail(f"{file.name} is not valid JSON: {error}") from None
    if not isinstance(layout, dict) or not isinstance(layout.get("name"), str) or not layout["name"].strip():
        raise fail(f"{file.name} is not a form layout: it needs the document type in \"name\"")
    return layout


def fields_of(record: dict | None) -> dict[str, dict]:
    return {field["fieldname"]: field for field in ((record or {}).get("extracted_schema") or {}).get("fields") or []}


def changes(before: dict | None, after: dict) -> list[str]:
    old, new = fields_of(before), fields_of(after)
    groups = (("Adds", [name for name in new if name not in old]), ("Removes", [name for name in old if name not in new]),
              ("Changes", [name for name in new if name in old and new[name] != old[name]]))
    return [f"  {label}: {', '.join(names)}" for label, names in groups if names]


@app.command("apply")
def apply(file: Path = typer.Argument(..., help="A form layout, such as baobab/authoring/Task.document.json."),
          check: bool = typer.Option(False, "--check", help="Say what would change, and save nothing."),
          url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Save a form layout, with the same checks as the form builder. The server must run in builder mode."""
    layout = read_layout(file)
    document = layout["name"].strip()
    with management_errors():
        try:
            before = request(url, tenant, token_env, document)
        except HTTPError as error:
            if error.code != 404:
                raise
            before = None
            require_app(url, tenant, token_env, layout)
        after = request(url, tenant, token_env, document, {"vant_schema": layout}, check=check)
    state = "can be saved" if check else "saved"
    typer.echo(f"{document} {state}{'' if before else ' as a new document'}.")
    for line in changes(before, after):
        typer.echo(line)


@app.command("export")
def export(document: str, output: Path = typer.Option(None, help="File to write; prints it when left out."),
           url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Get a document's form layout, to change it and apply it again."""
    if output and output.exists():
        raise fail("Output already exists; choose a new path")
    with management_errors():
        layout = json.dumps(request(url, tenant, token_env, document)["vant_schema"], indent=2, ensure_ascii=False) + "\n"
        if output:
            output.write_text(layout, encoding="utf-8")
    typer.echo(str(output) if output else layout, nl=bool(output))


@app.command("drift")
def drift(document: str = typer.Argument(None, help="One document type; all of them when left out."),
          as_json: bool = typer.Option(False, "--json", help="Print the server's answer as JSON."),
          url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Say where the database differs from the documents. Changes nothing; exits with 1 when something needs doing."""
    with management_errors():
        query = f"?document={quote(document, safe='')}" if document else ""
        result = api_request(url, tenant, token_env, query, api="/api/system/schema")
    found = result["differences"]
    if as_json:
        typer.echo(json.dumps(result, indent=2))
    else:
        for name in dict.fromkeys(item.get("document") or item["table"] for item in found):
            typer.echo(name)
            for item in found:
                if (item.get("document") or item["table"]) == name:
                    typer.echo(f"  {item['field'] + ': ' if item.get('field') else ''}{item['detail']}.")
    open_items = sum(item["needs_action"] for item in found)
    if not as_json:
        count = result["checked"]
        typer.echo(f"{count} {'document' if count == 1 else 'documents'} checked, {open_items or 'nothing'} to look at.")
    if open_items:
        raise typer.Exit(1)
