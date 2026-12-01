"""Explicit live test entry point, including offline browser/driver provisioning."""
import argparse
import os
from pathlib import Path
import unittest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--live", action="store_true", help="Opt into the published synthetic login test site")
    parser.add_argument("--kind", choices=("chrome", "edge", "firefox"), default="chrome")
    parser.add_argument("--browser", help="Optional installed browser binary")
    parser.add_argument("--driver", help="Optional pre-provisioned matching driver executable")
    args = parser.parse_args()
    os.environ["BAOBAB_LIVE_BROWSER_TEST"] = "1" if args.live else "0"
    os.environ["BAOBAB_BOT_BROWSER_KIND"] = args.kind
    if args.browser: os.environ["BAOBAB_BOT_BROWSER"] = str(Path(args.browser).resolve())
    if args.driver: os.environ["BAOBAB_BOT_DRIVER_PATH"] = str(Path(args.driver).resolve())
    tests = unittest.defaultTestLoader.discover(str(Path(__file__).resolve().parents[1] / "tests"))
    return 0 if unittest.TextTestRunner(verbosity=2).run(tests).wasSuccessful() else 1


if __name__ == "__main__":
    raise SystemExit(main())
