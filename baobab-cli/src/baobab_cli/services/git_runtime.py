from __future__ import annotations

import subprocess
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class GitSyncResult:
    attempted: bool
    updated: bool
    skipped_reason: str | None = None


def sync_workspace_repo(repo_dir: Path) -> GitSyncResult:
    if not (repo_dir / ".git").exists():
        return GitSyncResult(attempted=False, updated=False, skipped_reason="no git repository found")

    if not is_worktree_clean(repo_dir):
        return GitSyncResult(
            attempted=False,
            updated=False,
            skipped_reason="workspace has uncommitted changes; skipped git pull",
        )

    completed = run_git(["pull", "--ff-only"], cwd=repo_dir)
    output = "\n".join(filter(None, [completed.stdout.strip(), completed.stderr.strip()]))
    updated = "Already up to date." not in output
    return GitSyncResult(attempted=True, updated=updated)


def is_worktree_clean(repo_dir: Path) -> bool:
    completed = run_git(["status", "--porcelain"], cwd=repo_dir)
    return not (completed.stdout or "").strip()


def run_git(args: list[str], *, cwd: Path) -> subprocess.CompletedProcess[str]:
    completed = subprocess.run(
        ["git", *args],
        cwd=cwd,
        text=True, encoding="utf-8", errors="replace",
        capture_output=True,
        check=False,
        shell=False,
    )
    if completed.returncode != 0:
        raise ValueError(
            "git command failed.\n"
            f"command: git {' '.join(args)}\n"
            f"stdout:\n{completed.stdout}\n"
            f"stderr:\n{completed.stderr}"
        )
    return completed
