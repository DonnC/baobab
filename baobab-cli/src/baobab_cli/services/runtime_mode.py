from __future__ import annotations

from dataclasses import dataclass

from baobab_cli.services.workspace import Workspace

BUILDER_MODE = "builder"
LIVE_MODE = "live"
VALID_RUNTIME_MODES = {BUILDER_MODE, LIVE_MODE}
RUNTIME_MODE_PATH = ("baobab", "runtime", "mode")


@dataclass(frozen=True)
class RuntimeModeState:
    mode: str
    config_path: str


def get_runtime_mode(workspace: Workspace) -> RuntimeModeState:
    config_path = workspace.server_dir / "src/main/resources/application.yml"
    mode = BUILDER_MODE
    if config_path.exists():
        mode = _read_nested_value(config_path.read_text(encoding="utf-8"), RUNTIME_MODE_PATH) or BUILDER_MODE
    return RuntimeModeState(mode=mode, config_path=str(config_path))


def set_runtime_mode(workspace: Workspace, mode: str) -> RuntimeModeState:
    normalized = mode.strip().lower()
    if normalized not in VALID_RUNTIME_MODES:
        valid = ", ".join(sorted(VALID_RUNTIME_MODES))
        raise ValueError(f"Runtime mode must be one of: {valid}")

    config_path = workspace.server_dir / "src/main/resources/application.yml"
    content = config_path.read_text(encoding="utf-8") if config_path.exists() else ""
    updated = _set_runtime_mode(content, normalized)
    config_path.write_text(updated, encoding="utf-8")
    return RuntimeModeState(mode=normalized, config_path=str(config_path))


def _read_nested_value(content: str, path: tuple[str, ...]) -> str | None:
    lines = content.splitlines()
    for index, line in enumerate(lines):
        if line.strip() != f"{path[0]}:":
            continue
        for nested_line in lines[index + 1:]:
            if nested_line and not nested_line.startswith(" "):
                return None
            if nested_line.strip() == f"{path[1]}:":
                continue
            stripped = nested_line.strip()
            prefix = f"{path[2]}:"
            if stripped.startswith(prefix):
                return stripped[len(prefix):].strip().strip('"').strip("'")
    return None


def _set_runtime_mode(content: str, mode: str) -> str:
    lines = content.splitlines()
    if not lines:
        return f"baobab:\n  runtime:\n    mode: \"{mode}\"\n"

    baobab_index = _find_line(lines, "baobab:", 0)
    if baobab_index is None:
        return content.rstrip() + f"\n\nbaobab:\n  runtime:\n    mode: \"{mode}\"\n"

    runtime_index = _find_child_line(lines, baobab_index, "runtime:", 2)
    if runtime_index is None:
        insert_at = _section_end(lines, baobab_index, 0)
        lines[insert_at:insert_at] = ["  runtime:", f"    mode: \"{mode}\""]
        return "\n".join(lines) + "\n"

    mode_index = _find_child_line(lines, runtime_index, "mode:", 4)
    if mode_index is None:
        insert_at = _section_end(lines, runtime_index, 2)
        lines[insert_at:insert_at] = [f"    mode: \"{mode}\""]
    else:
        lines[mode_index] = f"    mode: \"{mode}\""
    return "\n".join(lines) + "\n"


def _find_line(lines: list[str], token: str, indent: int) -> int | None:
    expected_prefix = " " * indent
    for index, line in enumerate(lines):
        if line.startswith(expected_prefix) and line.strip() == token:
            return index
    return None


def _find_child_line(lines: list[str], parent_index: int, token: str, indent: int) -> int | None:
    for index in range(parent_index + 1, len(lines)):
        line = lines[index]
        if line and len(line) - len(line.lstrip(" ")) < indent:
            return None
        if line.startswith(" " * indent) and line.strip().startswith(token):
            return index
    return None


def _section_end(lines: list[str], section_index: int, indent: int) -> int:
    for index in range(section_index + 1, len(lines)):
        line = lines[index]
        if line and len(line) - len(line.lstrip(" ")) <= indent:
            return index
    return len(lines)
