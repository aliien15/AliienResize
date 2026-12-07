"""Regression tests for push selection. No Maven installation required."""
import importlib.util
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('checks', Path(__file__).with_name('run-checks.py'))
checks = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checks)


class SelectionTest(unittest.TestCase):
    def set_up(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)

        root_patch = patch.object(checks, 'ROOT', self.root)
        root_patch.start()
        self.addCleanup(root_patch.stop)

        for path in set(checks.AFFECTED) | checks.SUPPORT_FILES:
            file = self.root / path
            file.parent.mkdir(parents=True, exist_ok=True)
            file.touch()

    setUp = set_up  # unittest calls this exact name before each test.

    def select(self, *paths, status=0):
        result = subprocess.CompletedProcess([], status, ('\0'.join(paths) + '\0').encode())
        with patch.object(subprocess, 'run', return_value=result):
            suites = checks.selected_tests('a' * 40)

        return suites

    def test_union_across_push(self):
        self.assertEqual(['DatabaseTest', 'LayoutTest'], self.select(
            checks.SOURCE + 'database/options/H2.kt',
            checks.SOURCE + 'database/options/MySQL.kt',
            'src/test/kotlin/LayoutTest.kt',
        ))

    def test_unknown_or_deleted_paths_run_everything(self):
        path = checks.SOURCE + 'utils/FileUtils.kt'
        self.assertEqual(['PurchaseLogTest', 'PurchaseTest'], self.select(path))
        self.assertEqual([], self.select(path, 'pom.xml'))

        (self.root / path).unlink()
        self.assertEqual([], self.select(path))

    def test_shared_components_select_all_consumers_once(self):
        self.assertEqual(['EconomyTest', 'MenuTest', 'PurchaseTest'], self.select(
            checks.SOURCE + 'economy/currencyOptions/Experience.kt',
            checks.SOURCE + 'menus/main/ResizeMenu.kt',
            'src/test/kotlin/PurchaseTest.kt',
        ))

    def test_fixture_and_probe_changes_run_everything(self):
        for path in checks.SUPPORT_FILES:
            with self.subTest(path=path):
                self.assertEqual([], self.select(path))

    def test_each_suite_can_run_individually(self):
        for suite in checks.SUITES:
            with self.subTest(suite=suite):
                self.assertEqual([suite], self.select(f'src/test/kotlin/{suite}.kt'))

    def test_missing_history_or_new_suite_runs_everything(self):
        path = 'src/test/kotlin/LayoutTest.kt'
        self.assertEqual([], self.select(path, status=128))
        self.assertEqual([], checks.selected_tests(None))
        self.assertEqual([], checks.selected_tests('0' * 40))

        (self.root / 'src/test/kotlin/NewTest.kt').touch()
        self.assertEqual([], self.select(path))


if __name__ == '__main__':
    unittest.main()
