"""Libraries that would clash in the one classloader every installed app shares.

The framework's own libraries always win, because the app classloader asks the framework first,
so an app shipping another version of one is running against code it was not built with. Between
apps, whichever JAR comes first wins. Both are refused before anything is stopped.
"""
import re
import zipfile
from pathlib import Path, PurePosixPath

JAR = re.compile(r'^(?P<name>.+?)-(?P<version>\d[0-9A-Za-z.+_-]*)\.jar$')


def coordinates(filename: str) -> tuple[str, str] | None:
    """The library name and version from a Maven-style file name, such as commons-text-1.12.0.jar."""
    match = JAR.match(PurePosixPath(filename).name)
    return (match['name'], match['version']) if match else None


def framework_libraries(workspace) -> dict[str, set[str]]:
    """Libraries inside the server JAR, or empty when no server is built or installed yet."""
    jar = workspace.server_dir / 'server.jar'
    if not jar.is_file():
        from baobab_cli.services.maven import server_jar_path
        try:
            jar = server_jar_path(workspace.server_dir)
        except ValueError:
            return {}
    try:
        with zipfile.ZipFile(jar) as server:
            return versions(n for n in server.namelist() if n.startswith('BOOT-INF/lib/') and n.endswith('.jar'))
    except zipfile.BadZipFile:
        return {}  # Not a Spring Boot JAR; starting it fails on its own, with a clearer error.


def installed_libraries(workspace, *, excluding=()) -> dict[str, tuple[str, str]]:
    """name -> (version, app) for the libraries installed apps ship, leaving out the apps being replaced."""
    found: dict[str, tuple[str, str]] = {}
    if not workspace.apps_dir.is_dir():
        return found
    for app in sorted(path for path in workspace.apps_dir.iterdir() if path.is_dir() and path.name not in excluding):
        for jar in sorted((app / 'lib').glob('*.jar')):
            parsed = coordinates(jar.name)
            if parsed:
                found.setdefault(parsed[0], (parsed[1], app.name))
    return found


def check_against_framework(libraries, framework: dict[str, set[str]], app: str) -> None:
    problems = []
    for name, version in pairs(libraries):
        if name in framework and version not in framework[name]:
            problems.append(f'{name} {version} (the framework ships {" and ".join(sorted(framework[name]))})')
    if problems:
        raise ValueError(f'{app} bundles different versions of libraries the framework already provides: '
                         + '; '.join(problems) + '. The framework version is the one that loads, so build '
                         'against it: align the version, or mark the dependency provided.')


def check_against_apps(libraries, installed: dict[str, tuple[str, str]], app: str) -> None:
    problems = []
    for name, version in pairs(libraries):
        if name in installed and installed[name][0] != version:
            other_version, other_app = installed[name]
            problems.append(f'{name} {version} (app {other_app} ships {other_version})')
    if problems:
        raise ValueError(f'{app} needs library versions that clash with installed apps: ' + '; '.join(problems)
                         + '. All apps share one classloader, so only one version can load. Align the versions, '
                         'or move the library into a shared app both depend on.')


def versions(names) -> dict[str, set[str]]:
    """name -> versions. Different libraries can share a file name, such as jackson-core 2 and 3, and load together."""
    found: dict[str, set[str]] = {}
    for name, version in pairs(names):
        found.setdefault(name, set()).add(version)
    return found


def pairs(names) -> list[tuple[str, str]]:
    return [parsed for parsed in map(coordinates, names) if parsed]
