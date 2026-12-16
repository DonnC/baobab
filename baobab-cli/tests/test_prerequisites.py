import unittest

from baobab_cli.services.prerequisites import node_supported


class NodeVersionTest(unittest.TestCase):
    def test_supported_lines(self):
        for version in [(22, 22, 3), (22, 23, 0), (24, 15, 0), (26, 0, 0), (26, 13, 0), (28, 1, 0)]:
            with self.subTest(version=version):
                self.assertTrue(node_supported(*version))

    def test_old_or_odd_numbered_releases_are_refused(self):
        for version in [(18, 20, 0), (20, 19, 0), (21, 7, 0), (22, 22, 2), (23, 1, 0), (24, 14, 9), (25, 2, 0), (27, 0, 0)]:
            with self.subTest(version=version):
                self.assertFalse(node_supported(*version))


if __name__ == "__main__":
    unittest.main()
