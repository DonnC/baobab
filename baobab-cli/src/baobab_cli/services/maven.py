from __future__ import annotations

import subprocess
from pathlib import Path

from baobab_cli.services.java_runtime import resolve_java
from baobab_cli.services.workspace import Workspace


def build_modules(
    workspace: Workspace,
    modules: list[str],
    *,
    skip_tests: bool = True,
) -> None:
    command = maven_command_prefix(workspace)
    command.extend(["-pl", ",".join(modules), "-am", "package"])
    if skip_tests:
        command.append("-Dmaven.test.skip=true")

    completed = subprocess.run(
        command,
        cwd=workspace.root,
        text=True,
        capture_output=True,
        check=False,
        shell=False,
    )
    if completed.returncode != 0:
        raise ValueError(
            "Maven build failed.\n"
            f"stdout:\n{completed.stdout}\n"
            f"stderr:\n{completed.stderr}"
        )


def maven_command_prefix(workspace: Workspace) -> list[str]:
    mvn_command = str(Path(resolve_maven_command(workspace)))
    if Path(mvn_command).suffix.lower() == ".cmd":
        return java_maven_command(Path(mvn_command), workspace)
    return [mvn_command]


def resolve_maven_command(workspace: Workspace) -> str:
    wrapper = workspace.maven_wrapper
    if wrapper.suffix.lower() != ".cmd":
        return str(wrapper)

    bootstrap = (
        "& { "
        "$scriptDir = \"$((Get-Location).Path)\\\\\"; "
        "$script = 'mvnw.cmd'; "
        "Invoke-Command -ScriptBlock ([Scriptblock]::Create((Get-Content -Raw '.\\\\mvnw.cmd'))) -NoNewScope "
        "} -version"
    )
    completed = subprocess.run(
        ["powershell.exe", "-NoProfile", "-Command", bootstrap],
        cwd=workspace.root,
        text=True,
        capture_output=True,
        check=False,
        shell=False,
    )
    output = (completed.stdout or "") + "\n" + (completed.stderr or "")
    for line in output.splitlines():
        if line.startswith("MVN_CMD="):
            return line.split("=", 1)[1].strip()

    java = resolve_java()
    maven_home = workspace.root / ".mvn" / "wrapper"
    raise ValueError(
        "Failed to resolve the Maven wrapper command.\n"
        f"stdout:\n{completed.stdout}\n"
        f"stderr:\n{completed.stderr}\n"
        f"Java used: {java}\n"
        f"Wrapper directory: {maven_home}"
    )


def java_maven_command(mvn_command: Path, workspace: Workspace) -> list[str]:
    maven_home = mvn_command.parent.parent
    boot_dir = maven_home / "boot"
    try:
        classworlds = next(boot_dir.glob("plexus-classworlds-*.jar"))
    except StopIteration as error:
        raise ValueError(f"No plexus-classworlds jar was found in {boot_dir}") from error

    java = resolve_java()
    return [
        java,
        "-classpath",
        str(classworlds),
        f"-Dclassworlds.conf={maven_home / 'bin' / 'm2.conf'}",
        f"-Dmaven.home={maven_home}",
        f"-Dmaven.multiModuleProjectDirectory={workspace.root}",
        "org.codehaus.plexus.classworlds.launcher.Launcher",
    ]


def server_jar_path(server_dir: Path) -> Path:
    target_dir = server_dir / "target"
    if not target_dir.exists():
        raise ValueError(f"Server target directory does not exist yet: {target_dir}")
    candidates = sorted(
        path for path in target_dir.glob("baobab-server-*.jar")
        if not path.name.endswith(".jar.original")
    )
    if not candidates:
        raise ValueError(f"No built Baobab server jar was found in {target_dir}")
    return candidates[-1]
