"""Notifications through the same API as Desk (experimental)."""
import json
from urllib.parse import quote
import typer
from baobab_cli.errors import fail
from baobab_cli.commands.rpa import management_errors, URL, TENANT, TOKEN_ENV
from baobab_cli.commands.data_import import request as api_request, echo

app = typer.Typer(help="Send notifications and test Notification Channels (experimental).")
KINDS = {"user", "role", "email", "phone"}


def request(url, tenant, token_env, path, data):
    return api_request(url, tenant, token_env, path, json.dumps(data).encode(), api="/api/notifications")


def recipient(value: str) -> dict:
    kind, _, target = value.partition(":")
    if not target:
        return {"kind": "user", "value": value}
    if kind not in KINDS:
        raise fail(f"Recipient {value!r}: use user:, role:, email: or phone:")
    return {"kind": kind, "value": target}


@app.command("test")
def test(channel: str, to: str = typer.Option("", help="Address to send to; your own by default."),
         url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Send a test through a Notification Channel."""
    with management_errors():
        echo(request(url, tenant, token_env, "/channels/" + quote(channel, safe="") + "/test", {"to": to} if to else {}))


@app.command("send")
def send(to: list[str] = typer.Option(..., help="user@example.org, user:, role:, email: or phone:; repeat for more."),
         subject: str = typer.Option(""), body: str = typer.Option("", help="HTML body."),
         event: str = typer.Option(""), template: str = typer.Option(""),
         channel: list[str] = typer.Option([], help="Channel type, such as system or email; repeat for more."),
         link: str = typer.Option(""), url: str = URL, tenant: str = TENANT, token_env: str = TOKEN_ENV):
    """Send a notification. Without --channel, in-app."""
    if not (subject or body or event or template):
        raise fail("Give --subject, --body, --event or --template")
    payload = {"recipients": [recipient(value) for value in to], "channels": channel,
               "subject": subject, "body": body, "event": event, "template": template, "link": link}
    with management_errors():
        echo(request(url, tenant, token_env, "", {key: value for key, value in payload.items() if value}))
