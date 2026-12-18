from __future__ import annotations

import json
import re
from dataclasses import dataclass
from pathlib import Path

from baobab_cli import __version__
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
    depends_on: list[str] = (),
    rpa: str | None = None,
    *,
    author: str,
    author_email: str,
) -> ScaffoldedApp:
    if rpa not in (None, 'java'):
        raise ValueError('Native app RPA template must be java. Use baobab rpa create for standalone Python/Java projects.')
    author, author_email = check_author(author, author_email)
    slug = slugify(name)
    artifact_id = f"baobab-{slug}"
    package_name = normalize_module_path(module_path)
    module_dir = workspace.apps_dir / artifact_id

    if module_dir.exists():
        raise ValueError(f"App module already exists: {module_dir}")

    app_label = (label or name).strip()
    app_id = slug
    required = resolve_dependencies(workspace, depends_on)
    write_text(module_dir / "pom.xml", pom_xml(artifact_id, required, automation=bool(rpa), framework_version=framework_version(workspace.root)))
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
            "dependencies": ["baobab-core", *(f"{app['app_id']} >={app['version']}" for app in required)],
            "installed": True,
            "enabled": True,
            "author": author,
            "author_email": author_email,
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

    write_text(module_dir / ".gitignore", "target/\nnode_modules/\n.angular/\ndist/\n.env*\n.baobab-proxy.json\n")
    if rpa:
        from baobab_cli.services.rpa_scaffold import scaffold_rpa
        scaffold_rpa(module_dir, package_name, slug, rpa)
    init_git_repository(module_dir)

    upsert_installed_app(workspace, app_id, artifact_id)

    return ScaffoldedApp(
        slug=slug,
        artifact_id=artifact_id,
        package_name=package_name,
        module_dir=module_dir,
    )


EMAIL = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
NO_AUTHOR = {"", "unknown"}


def check_author(author: str | None, email: str | None, email_required: bool = True) -> tuple[str, str]:
    """Every app has an owner: a name, and an email to reach them (apps made before it was asked for may lack one)."""
    author, email = (author or "").strip(), (email or "").strip()
    if author.lower() in NO_AUTHOR:
        raise ValueError("The app needs an author: pass --author.")
    if (email or email_required) and not EMAIL.match(email):
        raise ValueError(f"The author email is not valid: {email or 'empty'}. Pass --email.")
    return author, email


def git_config(key: str) -> str:
    """A default from git, such as user.name or user.email; empty when git has none."""
    import subprocess
    try:
        completed = subprocess.run(["git", "config", key], capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
    except OSError:
        return ""
    return completed.stdout.strip()


def init_git_repository(module_dir: Path) -> bool:
    """Each app is its own repository; the framework clone ignores baobab-apps/."""
    import shutil
    import subprocess
    if shutil.which("git") is None:
        return False
    completed = subprocess.run(["git", "init", "--quiet"], cwd=module_dir, capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
    if completed.returncode == 0:
        subprocess.run(["git", "symbolic-ref", "HEAD", "refs/heads/main"], cwd=module_dir, capture_output=True, check=False)
    return completed.returncode == 0


def resolve_dependencies(workspace: Workspace, depends_on: list[str]) -> list[dict]:
    from baobab_cli.services.app_dependencies import workspace_manifests
    present = workspace_manifests(workspace)
    missing = [name for name in depends_on if name not in present]
    if missing:
        raise ValueError(f"Dependency apps must be in {workspace.apps_dir} first: {', '.join(missing)}")
    required = {present[name]['app_id']: present[name] for name in depends_on}.values()
    return [dict(app, maven_version=app_maven_version(workspace, app)) for app in required]


def app_maven_version(workspace: Workspace, app: dict) -> str:
    import xml.etree.ElementTree as ET
    pom_path = workspace.apps_dir / app["artifact_id"] / "pom.xml"
    if not pom_path.is_file():
        raise ValueError(f"Dependency app {app['app_id']} needs its source module (pom.xml) in {workspace.apps_dir}")
    pom = ET.parse(pom_path).getroot()
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    return pom.findtext("m:version", namespaces=ns) or pom.findtext("m:parent/m:version", namespaces=ns) or app["version"]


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


def write_json(path: Path, payload: dict[str, object]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")


def write_text(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def framework_version(root: Path) -> str:
    """The framework version of this checkout: the baobab-parent version in its root pom.xml."""
    pom = root / "pom.xml"
    if pom.is_file():
        match = re.search(r"<artifactId>baobab-parent</artifactId>\s*<version>([^<]+)</version>", pom.read_text(encoding="utf-8"))
        if match:
            return match.group(1)
    return __version__


def pom_xml(artifact_id: str, required: list[dict] = (), *, automation: bool = False, framework_version: str = __version__) -> str:
    # Dependency apps are provided at runtime by their own installed release.
    app_dependencies = "".join(f"""
        <dependency>
            <groupId>com.baobab</groupId>
            <artifactId>{app['artifact_id']}</artifactId>
            <version>{app['maven_version']}</version>
            <scope>provided</scope>
        </dependency>""" for app in required)
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <parent>
        <groupId>com.baobab</groupId>
        <artifactId>baobab-parent</artifactId>
        <version>{framework_version}</version>
        <relativePath>../../pom.xml</relativePath>
    </parent>

    <artifactId>{artifact_id}</artifactId>
    <name>{artifact_id}</name>

    <dependencies>{'''
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-autoconfigure</artifactId>
            <scope>provided</scope>
        </dependency>''' if automation else ''}
        <dependency>
            <groupId>com.baobab</groupId>
            <artifactId>baobab-core</artifactId>
            <version>${{project.version}}</version>
        </dependency>
        <dependency>
            <!-- Your own @RestController classes; the Baobab server supplies Spring MVC at run time. -->
            <groupId>org.springframework</groupId>
            <artifactId>spring-web</artifactId>
            <scope>provided</scope>
        </dependency>
        <dependency>
            <groupId>org.projectlombok</groupId>
            <artifactId>lombok</artifactId>
            <version>${{lombok.version}}</version>
            <scope>provided</scope>
        </dependency>{app_dependencies}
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
