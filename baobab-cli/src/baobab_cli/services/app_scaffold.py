from __future__ import annotations

import json
import re
from dataclasses import dataclass
from pathlib import Path

from baobab_cli.services.installed_apps_state import upsert_installed_app
from baobab_cli.services.workspace import Workspace


@dataclass(frozen=True)
class ScaffoldedApp:
    slug: str
    artifact_id: str
    package_name: str
    module_dir: Path


def scaffold_app(
    workspace: Workspace,
    name: str,
    description: str,
    module_path: str,
    notes: str = "",
    label: str | None = None,
) -> ScaffoldedApp:
    slug = slugify(name)
    artifact_id = f"baobab-{slug}"
    package_name = normalize_module_path(module_path)
    module_dir = workspace.apps_dir / artifact_id

    if module_dir.exists():
        raise ValueError(f"App module already exists: {module_dir}")

    app_label = (label or name).strip()
    app_id = slug

    write_text(module_dir / "pom.xml", pom_xml(artifact_id))
    write_json(
        module_dir / "src/main/resources/baobab-app.json",
        {
            "app_id": app_id,
            "app_name": artifact_id,
            "app_label": app_label,
            "package_name": package_name,
            "artifact_id": artifact_id,
            "version": "0.1.0",
            "manifest_version": "1",
            "dependencies": ["baobab-core"],
            "installed": True,
            "enabled": True,
            "author": "Baobab Team",
            "description": description.strip(),
            "notes": notes.strip(),
        },
    )
    write_text(module_dir / "README.md", readme_md(artifact_id, app_label, description, package_name, notes))
    write_text(module_dir / "src/main/resources/baobab/metadata/.gitkeep", "")
    write_text(
        module_dir / "src/main/java" / package_name.replace(".", "/") / "document" / "package-info.java",
        f"package {package_name}.document;\n",
    )
    write_text(
        module_dir / "src/main/java" / package_name.replace(".", "/") / "service" / "package-info.java",
        f"package {package_name}.service;\n",
    )
    write_text(
        module_dir / "src/test/java" / package_name.replace(".", "/") / "package-info.java",
        f"package {package_name};\n",
    )

    ensure_root_module(workspace.root / "pom.xml", f"baobab-apps/{artifact_id}")
    upsert_installed_app(workspace, app_id, artifact_id)

    return ScaffoldedApp(
        slug=slug,
        artifact_id=artifact_id,
        package_name=package_name,
        module_dir=module_dir,
    )


def slugify(name: str) -> str:
    normalized = re.sub(r"[^a-zA-Z0-9]+", "-", name.strip().lower()).strip("-")
    if not normalized:
        raise ValueError("App name must contain letters or numbers.")
    return normalized


def package_segment(slug: str) -> str:
    return slug.replace("-", "_")


def normalize_module_path(module_path: str) -> str:
    candidate = module_path.strip()
    if not candidate:
        raise ValueError("Module path must not be blank.")

    segments = candidate.split(".")
    if any(not segment for segment in segments):
        raise ValueError("Module path must be a dotted Java package like com.baobab.sales.")

    for segment in segments:
        if not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", segment):
            raise ValueError(f"Invalid module path segment: {segment}")
    return candidate


def ensure_root_module(root_pom: Path, module_path: str) -> None:
    source = root_pom.read_text(encoding="utf-8")
    module_entry = f"        <module>{module_path}</module>"
    if module_entry in source:
        return
    marker = "    </modules>"
    if marker not in source:
        raise ValueError(f"Could not locate </modules> in {root_pom}")
    updated = source.replace(marker, f"{module_entry}\n{marker}")
    root_pom.write_text(updated, encoding="utf-8")


def write_json(path: Path, payload: dict[str, object]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")


def write_text(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def pom_xml(artifact_id: str) -> str:
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <parent>
        <groupId>com.baobab</groupId>
        <artifactId>baobab-parent</artifactId>
        <version>0.1.0-SNAPSHOT</version>
        <relativePath>../../pom.xml</relativePath>
    </parent>

    <artifactId>{artifact_id}</artifactId>
    <name>{artifact_id}</name>

    <dependencies>
        <dependency>
            <groupId>com.baobab</groupId>
            <artifactId>baobab-core</artifactId>
            <version>${{project.version}}</version>
        </dependency>
        <dependency>
            <groupId>org.projectlombok</groupId>
            <artifactId>lombok</artifactId>
            <version>${{lombok.version}}</version>
            <scope>provided</scope>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>
</project>
"""


def readme_md(artifact_id: str, app_label: str, description: str, package_name: str, notes: str) -> str:
    return f"""# {artifact_id}

`{artifact_id}` is a Baobab app scaffold for {app_label}.

## Description

{description}

## Java Module Path

`{package_name}`

## Notes

{notes or "No additional notes recorded yet."}

Generated structure:

- documents in `src/main/java/.../document`
- services in `src/main/java/.../service`
- metadata in `src/main/resources/baobab/metadata`
- app manifest in `src/main/resources/baobab-app.json`
"""
