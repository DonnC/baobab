from __future__ import annotations

import shutil
import subprocess
import os
from contextlib import contextmanager
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

from baobab_cli.services.java_runtime import resolve_java, workspace_java_args
from baobab_cli.services.workspace import Workspace


@contextmanager
def reactor_descriptor(workspace: Workspace, modules: list[str]):
    """Build explicitly selected apps without committing their paths into core's POM."""
    pom = workspace.root / 'pom.xml'
    tree = ET.parse(pom)
    root = tree.getroot()
    namespace = root.tag.split('}', 1)[0] + '}' if '}' in root.tag else ''
    entries = root.find(namespace + 'modules')
    existing = {entry.text for entry in entries} if entries is not None else set()
    for profile in root.findall(namespace + 'profiles/' + namespace + 'profile'):
        activation = profile.find(namespace + 'activation/' + namespace + 'file/' + namespace + 'exists')
        if activation is not None and (workspace.root / (activation.text or '')).is_file():
            existing.update(entry.text for entry in profile.findall(namespace + 'modules/' + namespace + 'module'))
    additional = [module for module in modules if module.startswith('baobab-apps/') and module not in existing]
    if not additional:
        yield None
        return
    if entries is None: entries = ET.SubElement(root, namespace + 'modules')
    for module in dict.fromkeys(additional):
        ET.SubElement(entries, namespace + 'module').text = module
    if namespace: ET.register_namespace('', namespace[1:-1])
    with tempfile.NamedTemporaryFile(prefix='.baobab-reactor-', suffix='.xml', dir=workspace.root, delete=False) as stream:
        descriptor = Path(stream.name)
        tree.write(stream, encoding='utf-8', xml_declaration=True)
    try:
        yield descriptor
    finally:
        descriptor.unlink(missing_ok=True)


def build_modules(
    workspace: Workspace,
    modules: list[str],
    *,
    skip_tests: bool = False,
    runtime_dependencies: bool = False,
) -> None:
    command = maven_command_prefix(workspace)
    command.extend(["-pl", ",".join(modules), "-am", "package"])
    # Source apps need their third-party libraries at host startup too, not only in release ZIPs.
    if runtime_dependencies or any(module.startswith('baobab-apps/') for module in modules):
        command.extend(['dependency:copy-dependencies', '-DincludeScope=runtime',
                        '-DoutputDirectory=${project.build.directory}/runtime-lib'])
        # Maven only adds to this folder; a library left from before a version change would clash with the new one.
        for module in modules:
            shutil.rmtree(workspace.root / module / 'target/runtime-lib', ignore_errors=True)
    java_args = workspace_java_args(workspace.root)
    if java_args:
        # Surefire forks a separate JVM; quote paths containing spaces there.
        command.append('-Dbaobab.test.jvm.args=' + ' '.join(f'"{arg}"' for arg in java_args))
    if skip_tests:
        command.append("-Dmaven.test.skip=true")

    log_path = workspace.config_dir / "logs" / "build.out.log"
    log_path.parent.mkdir(parents=True, exist_ok=True)
    environment = dict(os.environ, JAVA_HOME=str(Path(resolve_java()).resolve().parent.parent))

    from baobab_cli.services.app_dependencies import module_closure
    with reactor_descriptor(workspace, module_closure(workspace, modules)) as descriptor:
        if descriptor: command.extend(['-f', str(descriptor)])
        completed = subprocess.run(
            command,
            cwd=workspace.root,
            text=True, encoding="utf-8", errors="replace",
            capture_output=True,
            check=False,
            shell=False,
            env=environment,
        )
    log_path.write_text((completed.stdout or "") + "\n" + (completed.stderr or ""), encoding="utf-8")
    if completed.returncode != 0:
        raise ValueError(build_failure(completed.stdout or "", log_path))


def build_failure(output: str, log_path: Path) -> str:
    """The lines that explain a failed build, not the last screenful of it."""
    lines = output.splitlines()
    errors = [line for line in lines if line.startswith("[ERROR]") and line.strip() != "[ERROR]"]
    summary = errors[:20] if errors else lines[-30:]
    hint = ""
    if "Unable to rename" in output and ".jar" in output:
        hint = " The running server keeps its JAR open; stop it with `baobab down` and try again."
    return f"Maven build failed.{hint}\n" + "\n".join(summary) + f"\nFull output: {log_path}"


def maven_command_prefix(workspace: Workspace) -> list[str]:
    mvn_command = str(Path(resolve_maven_command(workspace)))
    if Path(mvn_command).suffix.lower() == ".cmd":
        return java_maven_command(Path(mvn_command), workspace)
    return ["sh", mvn_command]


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
    # PowerShell 7 runners export their own module search path. Windows
    # PowerShell must reconstruct its defaults to find Utility/Archive cmdlets
    # during a cold wrapper download (a warm Maven cache hides this failure).
    environment = {key: value for key, value in os.environ.items()
                   if key.lower() != 'psmodulepath'}
    completed = subprocess.run(
        ["powershell.exe", "-NoProfile", "-Command", bootstrap],
        cwd=workspace.root,
        text=True, encoding="utf-8", errors="replace",
        capture_output=True,
        check=False,
        shell=False,
        env=environment,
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
        *workspace_java_args(workspace.root),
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
    candidates = [path for path in target_dir.glob("baobab-server-*.jar") if not path.name.endswith(".jar.original")]
    if not candidates:
        raise ValueError(f"No built Baobab server jar was found in {target_dir}")
    # The latest build wins: after a version change the old jar stays in target/ until a clean build.
    return max(candidates, key=lambda path: (path.stat().st_mtime, path.name))
