from __future__ import annotations

import json
from dataclasses import dataclass

from baobab_cli.services.workspace import Workspace


@dataclass(frozen=True)
class EngineState:
    pid: int | None
    command: str
    jar_path: str | None = None
    log_path: str | None = None


def load_engine_state(workspace: Workspace) -> EngineState | None:
    state_file = workspace.state_dir / "engine.json"
    if not state_file.exists():
        return None

    payload = json.loads(state_file.read_text(encoding="utf-8"))
    return EngineState(
        pid=payload.get("pid"),
        command=payload.get("command", "unknown"),
        jar_path=payload.get("jar_path"),
        log_path=payload.get("log_path"),
    )
