"""A new command or API that no skill mentions is invisible to agents, so it fails here."""
import re
import unittest
from pathlib import Path

import typer

from baobab_cli.cli import app

ROOT = Path(__file__).resolve().parents[2]
SKILLS = ROOT / ".agents" / "skills"
FACADE = ROOT / "baobab-core" / "src" / "main" / "java" / "com" / "baobab" / "core" / "Baobab.java"


class DocsCurrentTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.skills = "\n".join(path.read_text(encoding="utf-8") for path in sorted(SKILLS.rglob("*.md")))

    def test_skills_mention_every_command(self):
        commands = typer.main.get_command(app).commands
        missing = [name for name in commands if not re.search(rf"baobab {re.escape(name)}\b", self.skills)]
        self.assertEqual(missing, [], "Describe these commands in .agents/skills/baobab-cli/SKILL.md")

    def test_skills_mention_every_entry_point_of_baobab(self):
        methods = set(re.findall(r"public static (?:<[^>]+> )?[\w.<>?, ]+ (\w+)\(", FACADE.read_text(encoding="utf-8")))
        missing = sorted(name for name in methods if f"Baobab.{name}(" not in self.skills)
        self.assertEqual(missing, [], "Describe these methods of Baobab in the skill they belong to")


if __name__ == "__main__":
    unittest.main()
