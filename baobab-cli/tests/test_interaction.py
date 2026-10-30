import io
from pathlib import Path

import pytest
import typer

from baobab_cli import interaction
from baobab_cli.services.maven import build_failure


def test_questions_use_defaults_without_a_terminal(monkeypatch):
    monkeypatch.setattr("sys.stdin", io.StringIO(""))
    assert interaction.confirm("Include files?", default=False) is False
    assert interaction.confirm("Delete app?") is False
    assert interaction.prompt("General notes", default="") == ""
    with pytest.raises(typer.Exit):
        interaction.prompt("App name", option="--name")


def test_build_failure_shows_the_errors_and_explains_a_locked_jar():
    output = "\n".join(["[INFO] noise"] * 200 + [
        "[ERROR] Failed to execute goal repackage: Unable to rename 'baobab-server.jar'",
        "[ERROR] ",
    ])
    message = build_failure(output, Path("build.out.log"))
    assert "[INFO] noise" not in message
    assert "Unable to rename" in message
    assert "baobab down" in message
    assert message.endswith("Full output: build.out.log")
