from __future__ import annotations

import os
import re
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlparse

from baobab_cli.services.workspace import Workspace


@dataclass(frozen=True)
class DatabaseConfig:
    url: str
    username: str
    password: str
    driver_class_name: str | None = None

    @property
    def database_name(self) -> str:
        parsed = urlparse(self.url.removeprefix("jdbc:"))
        return parsed.path.lstrip("/")

    @property
    def host(self) -> str:
        return urlparse(self.url.removeprefix("jdbc:")).hostname or "localhost"

    @property
    def port(self) -> int:
        parsed = urlparse(self.url.removeprefix("jdbc:"))
        return parsed.port or 5432


def resolve_database_config(workspace: Workspace) -> DatabaseConfig | None:
    env_config = config_from_environment()
    if env_config is not None:
        return env_config

    for candidate in configuration_candidates(workspace):
        config = config_from_yaml(candidate)
        if config is not None:
            return config
    return None


def config_from_environment() -> DatabaseConfig | None:
    url = os.getenv("BAOBAB_DATASOURCE_URL")
    username = os.getenv("BAOBAB_DATASOURCE_USERNAME")
    password = os.getenv("BAOBAB_DATASOURCE_PASSWORD")
    driver = os.getenv("BAOBAB_DATASOURCE_DRIVER_CLASS_NAME")
    if url and username is not None and password is not None:
        return DatabaseConfig(url=url, username=username, password=password, driver_class_name=driver)
    return None


def configuration_candidates(workspace: Workspace) -> list[Path]:
    resources_dir = workspace.server_dir / "src" / "main" / "resources"
    return [
        resources_dir / "application-local.yml",
        resources_dir / "application-dev.yml",
        resources_dir / "application.yml",
    ]


def config_from_yaml(path: Path) -> DatabaseConfig | None:
    if not path.exists():
        return None

    source = path.read_text(encoding="utf-8")
    url = yaml_value(source, ("baobab", "datasource", "url"))
    username = yaml_value(source, ("baobab", "datasource", "username"))
    password = yaml_value(source, ("baobab", "datasource", "password"))
    driver = yaml_value(source, ("baobab", "datasource", "driver-class-name"))
    if url and username is not None and password is not None:
        return DatabaseConfig(url=url, username=username, password=password, driver_class_name=driver)
    return None


def yaml_value(source: str, path: tuple[str, ...]) -> str | None:
    lines = source.splitlines()
    stack: list[tuple[int, str]] = []

    for raw_line in lines:
        if not raw_line.strip() or raw_line.lstrip().startswith("#"):
            continue
        indent = len(raw_line) - len(raw_line.lstrip(" "))
        line = raw_line.strip()
        if ":" not in line:
            continue
        key, _, value = line.partition(":")
        key = key.strip()
        value = value.strip()

        while stack and stack[-1][0] >= indent:
            stack.pop()
        current_path = tuple(entry[1] for entry in stack) + (key,)
        if current_path == path:
            return strip_yaml_scalar(value)
        if not value:
            stack.append((indent, key))
    return None


def strip_yaml_scalar(value: str) -> str:
    trimmed = value.strip()
    if trimmed.startswith(("'", '"')) and trimmed.endswith(("'", '"')) and len(trimmed) >= 2:
        return trimmed[1:-1]
    return trimmed


def ensure_postgres_url(url: str) -> None:
    if not re.match(r"^jdbc:postgresql://", url):
        raise ValueError("Backup commands currently support only jdbc:postgresql URLs.")


def is_postgres_url(url: str) -> bool:
    return bool(re.match(r"^jdbc:postgresql://", url))


def is_h2_file_url(url: str) -> bool:
    return bool(re.match(r"^jdbc:h2:file:", url))
