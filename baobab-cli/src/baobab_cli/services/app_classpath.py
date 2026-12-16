"""Make app-only libraries visible before Boot evaluates optional auto-configurations."""
from pathlib import Path
from baobab_cli.services.installed_apps_state import load_installed_apps_state
from baobab_cli.services import library_conflicts


# Java 25 packs object headers into 8 bytes, which lowers heap use at no cost in speed.
JVM_FLAGS = ['-XX:+UseCompactObjectHeaders']


def server_launch_arguments(workspace, jar: Path) -> list[str]:
    framework = library_conflicts.framework_libraries(workspace)
    installed = sorted((entry for entry in load_installed_apps_state(workspace).apps
                        if entry.installed and entry.enabled), key=lambda entry: entry.install_order)
    artifacts = {entry.artifact_id for entry in installed}
    seen = {}
    libraries = []
    for entry in installed:
        app = (workspace.apps_dir / entry.artifact_id).resolve()
        if workspace.apps_dir.resolve() not in app.parents:
            raise ValueError('Installed app path escapes the apps directory')
        for directory in (app / 'lib', app / 'target/runtime-lib'):
            for library in sorted(directory.glob('*.jar')):
                coordinates = library_conflicts.coordinates(library.name)
                if coordinates and coordinates[0] in artifacts:
                    continue  # App classes are registered separately, not loaded twice as libraries.
                library_conflicts.check_against_framework([library.name], framework, entry.app_id)
                if coordinates and coordinates[0] in framework:
                    continue
                library_conflicts.check_against_apps([library.name], seen, entry.app_id)
                key = coordinates[0] if coordinates else library.name
                if key in seen:
                    continue
                seen[key] = (coordinates[1] if coordinates else '', entry.app_id)
                uri = library.resolve().as_uri()
                if ',' in uri:
                    raise ValueError('App library paths cannot contain commas (Boot loader.path delimiter)')
                libraries.append(uri)
    if not libraries:
        return [*JVM_FLAGS, '-jar', str(jar)]
    # Boot optional configurations are parent-loaded. A child-only Gson, for example,
    # passes a presence condition but cannot be resolved by that parent configuration.
    return [*JVM_FLAGS, '-Dloader.path=' + ','.join(libraries), '-cp', str(jar),
            'org.springframework.boot.loader.launch.PropertiesLauncher']
