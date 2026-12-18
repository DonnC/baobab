#!/usr/bin/env python3
"""Gives a running Baobab the look in this folder, and puts the earlier one back.

    python3 rebrand.py apply
    python3 rebrand.py reset

BAOBAB_URL, BAOBAB_TENANT, BAOBAB_USER and BAOBAB_PASSWORD name another server or account.
"""
import getpass
import json
import os
import sys
import urllib.error
import urllib.request
import uuid
from pathlib import Path

HERE = Path(__file__).resolve().parent
URL = os.environ.get("BAOBAB_URL", "http://127.0.0.1:8080").rstrip("/")
TENANT = os.environ.get("BAOBAB_TENANT", "default")
USER = os.environ.get("BAOBAB_USER", "developer@baobab.local")
LOCAL = URL.startswith(("http://127.0.0.1", "http://localhost"))
BRANDING = "/api/document/Branding/Branding"
IMAGES = {"logo": "logo.png", "logo_dark": "logo-dark.png", "favicon": "favicon.png", "sign_in_background": "background.png"}
TEXTS = ["product_name", "brand_color", "sidebar_color", "support_url", "sign_in_heading", "sign_in_message",
         "terms_url", "privacy_url", "sign_in_css"]


def earlier_file():
    """Next to the workspace's other local state, which is never committed."""
    root = next((folder for folder in HERE.parents if (folder / ".baobab").is_dir()), HERE)
    return root / ".baobab" / "rebrand-earlier.json" if root != HERE else HERE / "rebrand-earlier.json"


def call(method, path, body=None, token=None, content_type="application/json"):
    data = json.dumps(body).encode() if isinstance(body, dict) else body
    request = urllib.request.Request(URL + path, data=data, method=method,
                                     headers={"Content-Type": content_type, "X-Baobab-Tenant": TENANT})
    if token:
        request.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return json.loads(response.read() or b"{}")
    except urllib.error.HTTPError as error:
        detail = error.read().decode(errors="replace")
        try:
            detail = json.loads(detail).get("detail", detail)
        except ValueError:
            pass
        sys.exit(f"{method} {path}: {error.code} {detail}")
    except urllib.error.URLError as error:
        sys.exit(f"{URL} does not answer: {error.reason}")


def sign_in():
    password = os.environ.get("BAOBAB_PASSWORD")
    if not password:
        password = "developer-secret" if LOCAL and USER == "developer@baobab.local" else getpass.getpass(f"Password of {USER}: ")
    return call("POST", "/api/auth/login", {"username": USER, "password": password})["accessToken"]


def upload(token, record_id, name):
    boundary = uuid.uuid4().hex
    fields = {"documentType": "Branding", "documentId": record_id, "isPrivate": "false"}
    parts = [f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode() for key, value in fields.items()]
    parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\nContent-Type: image/png\r\n\r\n'.encode())
    body = b"".join(parts) + (HERE / name).read_bytes() + f"\r\n--{boundary}--\r\n".encode()
    return call("POST", "/api/core/files/upload", body, token, f"multipart/form-data; boundary={boundary}")


def apply():
    token, earlier = sign_in(), earlier_file()
    now = call("GET", BRANDING, token=token)
    if not earlier.exists():
        earlier.parent.mkdir(exist_ok=True)
        earlier.write_text(json.dumps({key: now.get(key) for key in [*TEXTS, *IMAGES]}, indent=2))
    look = json.loads((HERE / "branding.json").read_text())
    look["sign_in_css"] = (HERE / "sign-in.css").read_text()
    record = call("PUT", BRANDING, look, token)
    images = {field: upload(token, record["id"], name) for field, name in IMAGES.items() if (HERE / name).exists()}
    call("PUT", BRANDING, images, token)
    print(f"{look['product_name']} is on: {URL}/sso/apps. Desk shows it within a minute.")


def reset():
    earlier = earlier_file()
    if not earlier.exists():
        sys.exit("Nothing to put back.")
    call("PUT", BRANDING, json.loads(earlier.read_text()), sign_in())
    earlier.unlink()
    print("The earlier look is back.")


if __name__ == "__main__":
    actions = {"apply": apply, "reset": reset}
    if len(sys.argv) != 2 or sys.argv[1] not in actions:
        sys.exit(__doc__)
    actions[sys.argv[1]]()
