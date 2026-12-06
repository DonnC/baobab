"""Main-record import operations share the same API as Desk."""
import json
import os
from pathlib import Path
import uuid
from urllib.parse import quote, urlencode, urlparse
from urllib.request import Request, build_opener, HTTPRedirectHandler
import typer
from baobab_cli.errors import fail
from baobab_cli.commands.rpa import management_errors, URL, TENANT, TOKEN_ENV

app = typer.Typer(help="Import main records through the background import API.")


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def request(url, tenant, token_env, path, data=None, content_type="application/json", raw=False):
    address = urlparse(url)
    if address.scheme != "https" and not (address.scheme == "http" and address.hostname in {"localhost", "127.0.0.1", "::1"}):
        raise fail("Use HTTPS, or loopback HTTP for local testing")
    if address.username or address.password or address.query or address.fragment:
        raise fail("Invalid Baobab address")
    token = os.environ.get(token_env)
    if not token:
        raise fail(f"Set {token_env} to an authorized access token")
    req = Request(url.rstrip("/") + "/api/imports" + path, data=data, headers={
        "Authorization": "Bearer " + token, "X-Baobab-Tenant": tenant, "Content-Type": content_type})
    with build_opener(NoRedirect).open(req, timeout=60) as response:
        content = response.read(32 * 1024 * 1024 + 1)
        if len(content) > 32 * 1024 * 1024:
            raise fail("Response is too large; use paged row results")
        return content if raw else json.loads(content)


def echo(value):
    typer.echo(json.dumps(value, indent=2))


@app.command("upload")
def upload(document: str, file: Path, mode: str = typer.Option("Insert"), sheet: str = typer.Option(""),
           delimiter: str = typer.Option(","), url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Upload CSV/XLSX; parsing runs in the background. Returns the import ID."""
    with management_errors():
        if not file.is_file() or file.stat().st_size > 5 * 1024 * 1024:
            raise fail("Choose a file up to 5 MiB")
        if mode not in {"Insert", "Update"}:
            raise fail("Mode must be Insert or Update")
        boundary = "baobab" + uuid.uuid4().hex
        parts = []
        for key, value in dict(document=document, mode=mode, sheet=sheet, delimiter=delimiter).items():
            parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode())
        filename = file.name.replace('"', "_").replace("\r", "_").replace("\n", "_")
        parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{filename}"\r\nContent-Type: application/octet-stream\r\n\r\n'.encode() + file.read_bytes() + b"\r\n")
        parts.append(f"--{boundary}--\r\n".encode())
        echo(request(url, tenant, token_env, "", b"".join(parts), "multipart/form-data; boundary=" + boundary))


@app.command("template")
def template(document: str, output: Path = typer.Option(...), mode: str = typer.Option("Insert"),
             url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Download a CSV template for the selected document and mode."""
    with management_errors():
        if output.exists():
            raise fail("Output already exists; choose a new path")
        output.write_bytes(request(url, tenant, token_env, "/template?" + urlencode(dict(document=document, mode=mode)), raw=True))
    typer.echo(str(output))


@app.command("check")
def check(run: str, mapping: Path = typer.Option(..., help="JSON object mapping every source header to a field or an empty string."),
          clear: list[str] = typer.Option([], help="Mapped field whose empty cells should clear existing values."),
          url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Queue read-only preflight using an explicit column mapping."""
    with management_errors():
        columns = json.loads(mapping.read_text(encoding="utf-8"))
        if not isinstance(columns, dict) or not all(isinstance(k, str) and isinstance(v, str) for k, v in columns.items()):
            raise fail("Mapping must be a JSON object with string values")
        echo(request(url, tenant, token_env, "/" + quote(run, safe="") + "/check", json.dumps(dict(mapping=columns, clear=clear)).encode()))


@app.command("status")
def status(run: str, url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    with management_errors():
        echo(request(url, tenant, token_env, "/" + quote(run, safe="")))


@app.command("rows")
def rows(run: str, offset: int = typer.Option(0, min=0), url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    with management_errors():
        echo(request(url, tenant, token_env, "/" + quote(run, safe="") + "/rows?" + urlencode(dict(offset=offset))))


@app.command("list")
def list_imports(document: str, url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    with management_errors():
        echo(request(url, tenant, token_env, "?" + urlencode(dict(document=document))))


def control(action):
    def command(run: str, url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
        with management_errors():
            echo(request(url, tenant, token_env, "/" + quote(run, safe="") + "/" + action, b"{}"))
    return command


for _action in ("start", "cancel", "resume"):
    app.command(_action)(control(_action))


@app.command("errors")
def errors(run: str, output: Path = typer.Option(...), url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    with management_errors():
        if output.exists():
            raise fail("Output already exists; choose a new path")
        output.write_bytes(request(url, tenant, token_env, "/" + quote(run, safe="") + "/errors", raw=True))
    typer.echo(str(output))
