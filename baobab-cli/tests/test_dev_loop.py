import tempfile
import time
import unittest
from unittest.mock import patch
from pathlib import Path

from baobab_cli.services import dev_loop
from baobab_cli.services.installed_apps_state import upsert_installed_app
from tests.test_app_install import build_workspace, create_app_module


def touch(path, text='changed'):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text + str(time.monotonic_ns()))


class DevLoopTest(unittest.TestCase):
    def workspace(self, root):
        workspace = build_workspace(root)
        module = create_app_module(workspace, 'expenses', 'baobab-expenses')
        upsert_installed_app(workspace, 'expenses', 'baobab-expenses')
        touch(workspace.core_dir / 'src/main/java/Core.java')
        touch(workspace.server_dir / 'src/main/java/Server.java')
        touch(module / 'src/main/java/Expense.java')
        return workspace, module

    def run_until(self, workspace, change, cycles=1, fail=False):
        built, restarted, reports = [], [], []

        def build(_, modules):
            built.append(list(modules))
            if fail: raise ValueError('compile error [Expense.java]')

        def report(cycle):
            reports.append(cycle)

        # Edit after the baseline has actually been observed, not after a wall-clock guess.
        original_snapshot = dev_loop.snapshot
        remaining = len(dev_loop.watched_modules(workspace))
        def initial_then_edit(paths):
            nonlocal remaining
            observed = original_snapshot(paths)
            remaining -= 1
            if remaining == 0:
                change()
            return observed
        deadline = time.monotonic() + 10
        with patch.object(dev_loop, 'snapshot', side_effect=initial_then_edit):
            dev_loop.run_dev(workspace, build=build, restart=lambda _: restarted.append(True), report=report,
                             interval=0.05, settle=0.1,
                             should_stop=lambda: len(reports) >= cycles or time.monotonic() > deadline)
        return built, restarted, reports

    def test_watches_server_and_installed_apps_but_not_build_output_or_portals(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace, module = self.workspace(Path(temp))
            modules = dev_loop.watched_modules(workspace)
            self.assertEqual({'baobab-server', 'baobab-apps/baobab-expenses'}, set(modules))
            touch(module / 'target/classes/Expense.class')
            touch(module / 'src/main/resources/baobab/portals/customer/main.json')
            touch(module / 'src/main/resources/notes.txt')
            files = dev_loop.snapshot(modules['baobab-apps/baobab-expenses'])
            self.assertEqual(['Expense.java', 'baobab-app.json'], sorted(path.name for path in files))

    def test_app_change_rebuilds_only_that_app(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace, module = self.workspace(Path(temp))
            built, restarted, reports = self.run_until(
                workspace, lambda: touch(module / 'src/main/resources/baobab/metadata/Expense.bresource.json'))
            self.assertEqual([['baobab-apps/baobab-expenses']], built)
            self.assertEqual([True], restarted)
            self.assertTrue(reports[0].succeeded)

    def test_an_app_created_while_running_is_built_and_loaded(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace, _ = self.workspace(Path(temp))
            def create():
                created = create_app_module(workspace, 'loans', 'baobab-loans')
                touch(created / 'src/main/java/Loan.java')
                upsert_installed_app(workspace, 'loans', 'baobab-loans')
            built, restarted, _ = self.run_until(workspace, create)
            self.assertEqual([['baobab-apps/baobab-loans']], built)
            self.assertEqual([True], restarted)

    def test_an_app_removed_while_running_restarts_without_building(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace, _ = self.workspace(Path(temp))
            from baobab_cli.services.installed_apps_state import uninstall_installed_app
            built, restarted, reports = self.run_until(workspace, lambda: uninstall_installed_app(workspace, 'expenses'))
            self.assertEqual([], built)
            self.assertEqual([True], restarted)
            self.assertEqual(('baobab-apps/baobab-expenses',), reports[0].modules)

    def test_core_and_app_changes_build_together_with_server_last(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace, module = self.workspace(Path(temp))
            built, _, _ = self.run_until(workspace, lambda: (touch(workspace.core_dir / 'src/main/java/Core.java'),
                                                             touch(module / 'src/main/java/Expense.java')))
            self.assertEqual([['baobab-apps/baobab-expenses', 'baobab-server']], built)

    def test_failed_build_is_reported_and_does_not_restart(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace, module = self.workspace(Path(temp))
            _, restarted, reports = self.run_until(
                workspace, lambda: touch(module / 'src/main/java/Expense.java'), fail=True)
            self.assertEqual([], restarted)
            self.assertFalse(reports[0].succeeded)
            self.assertIn('compile error', reports[0].message)

    def server_write(self, workspace, path, text=None):
        """What the server does on a Desk design save: write (or delete) the file, then list it."""
        if text is None:
            path.unlink()
        else:
            touch(path, text)
        log = workspace.root / dev_loop.SERVER_WRITES_LOG
        log.parent.mkdir(parents=True, exist_ok=True)
        with log.open('a', encoding='utf-8') as out:
            out.write(f"{dev_loop.file_hash(path)}\t{path.resolve()}\n")

    def test_files_the_server_wrote_itself_do_not_rebuild_or_restart(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace, module = self.workspace(Path(temp))
            metadata = module / 'src/main/resources/baobab/metadata/Expense.bresource.json'
            touch(metadata)
            built, restarted, reports = self.run_until(workspace, lambda: (
                self.server_write(workspace, metadata, '{}'),
                self.server_write(workspace, module / 'src/main/java/Expense.java')))
            self.assertEqual([], built)
            self.assertEqual([], restarted)
            self.assertIn('already has it', reports[0].message)

    def test_an_edit_after_the_server_wrote_the_file_still_rebuilds(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace, module = self.workspace(Path(temp))
            layout = module / 'src/main/resources/baobab/authoring/Expense.document.json'
            def save_then_edit():
                self.server_write(workspace, layout, '{"from": "desk"}')
                touch(layout, '{"from": "editor"}')
            built, restarted, _ = self.run_until(workspace, save_then_edit)
            self.assertEqual([['baobab-apps/baobab-expenses']], built)
            self.assertEqual([True], restarted)

    def test_a_server_write_alongside_a_developer_edit_rebuilds(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace, module = self.workspace(Path(temp))
            built, _, _ = self.run_until(workspace, lambda: (
                self.server_write(workspace, module / 'src/main/resources/baobab/metadata/Expense.bresource.json', '{}'),
                touch(module / 'src/main/java/Expense.java')))
            self.assertEqual([['baobab-apps/baobab-expenses']], built)


if __name__ == '__main__':
    unittest.main()
