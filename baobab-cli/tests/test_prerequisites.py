import unittest

from baobab_cli.services.prerequisites import node_supported


class NodeVersionTest(unittest.TestCase):
    def test_supported_lines(self):
        for version in [(20, 19, 0), (22, 12, 0), (22, 23, 5), (24, 0, 0), (26, 13, 0), (28, 1, 0)]:
            with self.subTest(version=version):
                self.assertTrue(node_supported(*version))

    def test_old_or_odd_numbered_releases_are_refused(self):
        for version in [(18, 20, 0), (20, 18, 9), (21, 7, 0), (22, 11, 0), (23, 1, 0), (25, 2, 0)]:
            with self.subTest(version=version):
                self.assertFalse(node_supported(*version))


if __name__ == "__main__":
    unittest.main()
