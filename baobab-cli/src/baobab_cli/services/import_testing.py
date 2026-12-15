"""Run import acceptance checks against disposable H2 or an owned PostgreSQL container."""
import json
import os
import subprocess
import uuid
from pathlib import Path
from baobab_cli.services.maven import maven_command_prefix
from baobab_cli.services.postgres_testing import OwnedPostgres


def run_import_test(workspace, database="h2", performance=False):
    if database not in {"h2", "postgres"}:
        raise ValueError("Database must be h2 or postgres")
    run_id = uuid.uuid4().hex
    result = workspace.config_dir / "test-runs" / ("import-" + run_id)
    result.mkdir(parents=True)
    postgres = OwnedPostgres(run_id, result) if database == "postgres" else None
    env = dict(os.environ)
    env.pop("BAOBAB_IMPORT_TEST_URL", None)
    env.pop("BAOBAB_TEST_DB_PASSWORD", None)
    try:
        if postgres:
            config = postgres.start()
            env["BAOBAB_IMPORT_TEST_URL"] = config["baobab.datasource.url"]
            env["BAOBAB_TEST_DB_PASSWORD"] = postgres.password
        tests = "ImportIntegrationTest,ImportFileReaderTest,BackgroundJobQueueIntegrationTest" if not postgres else "ImportPostgresIntegrationTest,ImportFileReaderTest,BackgroundJobQueuePostgresIntegrationTest,BaobabUniqueFieldPostgresIntegrationTest,NotificationPostgresIntegrationTest,NotificationRulesPostgresIntegrationTest,RecordSharingPostgresIntegrationTest,ChildRowSavePostgresIntegrationTest,CodeFiltersPostgresIntegrationTest,MentionPostgresIntegrationTest,TaskPortalAccessPostgresIntegrationTest,ScheduledJobsPostgresIntegrationTest,JobConnectionLimitPostgresIntegrationTest"
        tests += ",CoreRecordAccessIntegrationTest,BaobabListQueryPlannerTest,AuditIntegrationTest"
        if performance:
            tests = "ImportPerformanceIntegrationTest"
            env["BAOBAB_IMPORT_PERFORMANCE"] = "1"
        command = [*maven_command_prefix(workspace), "-pl", "baobab-server", "-am", "test",
                   "-Dtest=" + tests, "-Dsurefire.failIfNoSpecifiedTests=false"]
        if performance:
            command.append("-Dbaobab.import.performance.report=" + str(result / "performance.json"))
        with (result / "verify.log").open("w", encoding="utf-8") as output:
            completed = subprocess.run(command, cwd=workspace.root, env=env, stdout=output, stderr=subprocess.STDOUT, check=False)
        (result / "result.json").write_text(json.dumps({"database": database, "exit_code": completed.returncode, "tests": tests}, indent=2) + "\n")
        if completed.returncode:
            raise ValueError(f"Import checks failed; see {result / 'verify.log'}")
        return result
    finally:
        if postgres:
            postgres.stop()


def start_import_review(workspace):
    """Leave a Project/Task-only scratch server and Desk running; normal down owns their PIDs."""
    from dataclasses import replace
    from baobab_cli.services.load_testing import isolated_settings, launch_isolated_server, await_isolated_server, stop_owned_process
    from baobab_cli.services.local_runtime import load_state, assert_port_free, start_desk, stop_desk, wait_until_ready
    from baobab_cli.services.engine_runtime import write_engine_state, clear_engine_state
    from baobab_cli.services.java_runtime import workspace_java_args
    from baobab_cli.services.maven import server_jar_path
    from baobab_cli.services.installed_apps_state import InstalledAppsState, InstalledAppEntry, save_installed_apps_state
    if load_state(workspace, "engine") or load_state(workspace, "desk"):
        raise ValueError("Run baobab down before starting an isolated import review")
    assert_port_free(8080)
    assert_port_free(4200)
    run_id = str(uuid.uuid4())
    root, settings = isolated_settings(workspace, run_id, 8080)
    root.mkdir(parents=True, exist_ok=False)
    review = replace(workspace, root=root, config_dir=root / ".baobab")
    save_installed_apps_state(review, InstalledAppsState(1, [InstalledAppEntry("task", "baobab-task", True, True, 10)]))
    settings["baobab.bootstrap.apps-directory"] = str(workspace.apps_dir)
    # Demo credentials are explicitly enabled only in this owned loopback test profile.
    settings["baobab.security.authentication.local.enabled"] = "true"
    settings["baobab.jobs.queues"] = "short:1,normal:2,long:1,reports:1"
    process = None
    desk = None
    try:
        process = launch_isolated_server(workspace, root, settings, workspace_java_args(workspace.root), bootstrap_root=root)
        await_isolated_server(process, "http://127.0.0.1:8080", run_id, root, 120)
        write_engine_state(workspace, pid=process.pid, command="import-review " + str(server_jar_path(workspace.server_dir)),
                           jar_path=server_jar_path(workspace.server_dir), log_path=root / "server.log")
        desk = start_desk(workspace)
        wait_until_ready("http://127.0.0.1:4200", Path(desk["log_path"]), timeout=120, pid=desk["pid"], since=0)
        (root / "review.json").write_text(json.dumps({"kind": "import-review", "url": "http://127.0.0.1:4200/desk/imports/Project", "pid": process.pid}, indent=2) + "\n")
        return root
    except BaseException:
        if desk:
            stop_desk(workspace, desk)
        if process:
            stop_owned_process(process)
        clear_engine_state(workspace)
        raise
