"""Publish a bot and allow one worker user to run it. Needs an operator token in BAOBAB_TOKEN.

    python tools/register.py rpa.json WORKER_USER [python|java|external]
"""
import os
import sys

from baobab_rpa import Client
from baobab_rpa.definition import Workflow


def main(argv):
    if len(argv) not in (2, 3):
        sys.exit(__doc__.strip())
    workflow = Workflow.load(argv[0])
    client = Client(os.getenv("BAOBAB_MANAGER_URL", "http://127.0.0.1:8080"), os.getenv("BAOBAB_TENANT", "default"),
                    os.environ["BAOBAB_TOKEN"])
    client.register(workflow, argv[1], runtime=argv[2] if len(argv) == 3 else "python")
    print(f"Registered {workflow.name} / {workflow.version} for {argv[1]}")


if __name__ == "__main__":
    main(sys.argv[1:])
