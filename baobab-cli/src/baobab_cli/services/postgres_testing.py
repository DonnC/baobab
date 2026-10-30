"""Own a fresh PostgreSQL container. Never connect to or remove the user's existing server."""
from __future__ import annotations
import json
import os
import re
import secrets
import subprocess
import time
from pathlib import Path


class OwnedPostgres:
    IMAGE = "postgres:16-alpine"
    LABEL = "baobab.test.run-id"

    def __init__(self, run_id: str, root: Path):
        self.run_id = run_id
        self.root = root
        self.database = "baobab_load_" + run_id.replace("-", "")
        self.password = secrets.token_urlsafe(32)
        self.container_id = None
        self.details = {}

    def command(self, args: list[str], *, timeout: int = 60) -> str:
        result = subprocess.run(["docker", *args], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout,
                                env=dict(os.environ, POSTGRES_PASSWORD=self.password), check=False)
        if result.returncode:
            # Docker diagnostics can include environment values. Never echo them through the CLI/report.
            raise ValueError(f"Owned PostgreSQL Docker operation failed ({args[0]}); check Docker availability/image")
        return result.stdout.strip()

    def start(self) -> dict[str, str]:
        self.container_id = self.command(["run", "--detach", "--rm", "--name", "baobab-test-" + self.run_id,
            "--label", f"{self.LABEL}={self.run_id}", "--publish", "127.0.0.1::5432",
            "--env", "POSTGRES_PASSWORD", "--env", "POSTGRES_USER=baobab_test",
            "--env", f"POSTGRES_DB={self.database}", self.IMAGE], timeout=180)
        if not re.fullmatch(r"[0-9a-f]{64}", self.container_id):
            raise ValueError("Docker did not return an owned container ID")
        self.assert_owned()
        mapping = self.command(["port", self.container_id, "5432/tcp"])
        if not re.fullmatch(r"127\.0\.0\.1:[0-9]+", mapping):
            raise ValueError("Owned PostgreSQL must publish only on loopback")
        port = int(mapping.split(":")[1])
        if not 1 <= port <= 65535:
            raise ValueError("Invalid PostgreSQL mapped port")
        self.details = {"run_id": self.run_id, "container_id": self.container_id, "host_port": port,
                        "database": self.database, "image": self.IMAGE,
                        "image_id": self.command(["inspect", "--format", "{{.Image}}", self.container_id])}
        (self.root / "postgres.json").write_text(json.dumps(self.details, indent=2) + "\n", encoding="utf-8")
        deadline = time.monotonic() + 60
        while True:
            try:
                self.command(["exec", self.container_id, "pg_isready", "-U", "baobab_test", "-d", self.database])
                break
            except ValueError:
                if time.monotonic() >= deadline:
                    raise ValueError("Owned PostgreSQL did not become ready")
                time.sleep(0.5)
        self.details["version"] = self.command(["exec", self.container_id, "postgres", "--version"])
        return {"baobab.datasource.url": f"jdbc:postgresql://127.0.0.1:{port}/{self.database}",
                "baobab.datasource.username": "baobab_test", "baobab.datasource.password": "${BAOBAB_TEST_DB_PASSWORD}",
                "baobab.datasource.driver-class-name": "org.postgresql.Driver", "baobab.testing.database": "postgres"}

    def assert_owned(self) -> None:
        if not self.container_id or not re.fullmatch(r"[0-9a-f]{64}", self.container_id):
            raise ValueError("Invalid PostgreSQL container ownership")
        label = self.command(["inspect", "--format", '{{index .Config.Labels "baobab.test.run-id"}}', self.container_id])
        if label != self.run_id:
            raise ValueError("PostgreSQL container ownership mismatch; refusing removal")

    def stop(self) -> None:
        if self.container_id:
            self.assert_owned()
            # --rm owns/removes only this fresh container and its anonymous test-data volume.
            self.command(["rm", "--force", self.container_id])
            self.container_id = None
