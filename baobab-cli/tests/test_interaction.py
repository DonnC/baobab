import io
from pathlib import Path
import unittest
from unittest import mock

import typer

from baobab_cli import interaction
from baobab_cli.services.maven import build_failure


class InteractionTest(unittest.TestCase):
    def test_questions_use_defaults_without_a_terminal(self):
        with mock.patch("sys.stdin", io.StringIO("")):
            self.assertIs(interaction.confirm("Include files?", default=False), False)
            self.assertIs(interaction.confirm("Delete app?"), False)
            self.assertEqual(interaction.prompt("General notes", default=""), "")
            with self.assertRaises(typer.Exit):
                interaction.prompt("App name", option="--name")

    def test_build_failure_shows_the_errors_and_explains_a_locked_jar(self):
        output = "\n".join(["[INFO] noise"] * 200 + [
            "[ERROR] Failed to execute goal repackage: Unable to rename 'baobab-server.jar'",
            "[ERROR] ",
        ])
        message = build_failure(output, Path("build.out.log"))
        self.assertNotIn("[INFO] noise", message)
        self.assertIn("Unable to rename", message)
        self.assertIn("baobab down", message)
        self.assertTrue(message.endswith("Full output: build.out.log"))


if __name__ == "__main__":
    unittest.main()
