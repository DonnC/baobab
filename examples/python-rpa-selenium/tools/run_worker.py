"""Authenticate interactively; keep the short-lived bearer only in worker memory."""
import getpass
import json
import os
from urllib.request import Request, build_opener, HTTPRedirectHandler

from baobab_rpa import Client
from bot import main


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def authenticate():
    url = os.environ.setdefault("BAOBAB_MANAGER_URL", "http://127.0.0.1:8080")
    tenant = os.environ.setdefault("BAOBAB_TENANT", "default")
    Client(url, tenant, "")  # Enforce HTTPS or loopback before transmitting credentials.
    username = os.getenv("BAOBAB_BOT_USERNAME") or input("Baobab username: ")
    password = os.getenv("BAOBAB_BOT_PASSWORD") or getpass.getpass("Baobab password: ")
    request = Request(url.rstrip("/") + "/api/auth/login",
                      data=json.dumps(dict(username=username, password=password)).encode(),
                      headers={"Content-Type": "application/json", "X-Baobab-Tenant": tenant})
    with build_opener(NoRedirect).open(request, timeout=30) as response:
        session = json.load(response)
    return session["accessToken"]


if __name__ == "__main__":
    os.environ.setdefault("BAOBAB_RESULT_SPOOL", os.path.abspath(".demo/spool"))
    if not os.environ.get("BAOBAB_TOKEN"):
        os.environ["BAOBAB_TOKEN"] = authenticate()
    main(["--managed"])
