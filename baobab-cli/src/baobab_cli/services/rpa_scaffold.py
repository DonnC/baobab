"""RPA templates use ordinary apps; the SDK snapshot comes from its single source tree."""
from pathlib import Path
from baobab_cli.services.app_scaffold import write_text, write_json


def sdk_sources():
    packaged = Path(__file__).resolve().parents[1] / '_rpa_sdk' / 'baobab_rpa'
    source = Path(__file__).resolve().parents[4] / 'baobab-rpa-sdk' / 'src' / 'baobab_rpa'
    selected = packaged if packaged.is_dir() else source
    if not (selected / 'worker.py').is_file():
        raise ValueError('This CLI distribution is missing its pinned RPA SDK snapshot')
    return selected


def scaffold_rpa(root, package, slug, language):
    from shutil import copy2
    implementation = slug + '.run@1'
    handler = '''
    @Bean("%sStep") AutomationStep botStep() {
        return new AutomationStep() {
            public String implementation() { return "%s"; }
            public StepResult execute(AutomationStepContext context) {
                context.checkControl();
                return StepResult.completed("DONE", Map.of("operationKey", context.operationKey()));
            }
        };
    }
''' % (slug, implementation) if language == 'java' else '''
    @Bean("%sWorkerGrant") AutomationWorkerGrant botWorkerGrant(
            @org.springframework.beans.factory.annotation.Value("${baobab.rpa.%s.tenant:default}") String tenant,
            @org.springframework.beans.factory.annotation.Value("${baobab.rpa.%s.principal:%s-worker}") String principal) {
        return new AutomationWorkerGrant(tenant, principal, Set.of("%s"), "%s");
    }
''' % (slug, slug, slug, slug, implementation, 'python' if language == 'python' else 'external')
    write_text(root / 'src/main/java' / package.replace('.', '/') / 'automation/BotConfiguration.java', f'''package {package}.automation;

import com.baobab.core.automation.*;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import java.util.*;

@Configuration("{slug}Automation")
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
public class BotConfiguration {{
    @Bean("{slug}Workflow") AutomationDefinition botWorkflow() {{
        return new AutomationDefinition("{slug}", "1", "run", Map.of(
            "run", new AutomationDefinition.Node("{implementation}", Map.of("DONE", "done"))), Set.of("done"));
    }}
{handler}}}
''')
    write_json(root / 'automation-contract.json', {'protocol': 'experimental-1', 'workflow': slug, 'version': '1',
        'implementation': implementation, 'language': language, 'managerOwnsRouting': True})
    if language != 'python':
        return
    worker = root / 'worker'
    for file in sdk_sources().glob('*.py'):
        target = worker / 'src/baobab_rpa' / file.name
        target.parent.mkdir(parents=True, exist_ok=True)
        copy2(file, target)
    write_text(worker / 'pyproject.toml', '''[build-system]
requires = ["hatchling>=1.27.0"]
build-backend = "hatchling.build"
[project]
name = "%s-worker"
version = "0.1.0"
requires-python = ">=3.10"
description = "Worker with pinned Baobab RPA SDK 0.1.0a1 snapshot"
[project.scripts]
run-bot = "bot:main"
[tool.hatch.build.targets.wheel]
packages = ["src/bot", "src/baobab_rpa"]
''' % slug)
    write_text(worker / 'src/bot/__init__.py', '''import os
import time
from baobab_rpa import Client, Worker, completed

def run(context):
    context.check_control()
    return completed("DONE", {"operationKey": context.operation_key})

def main():
    worker = Worker(Client(os.environ["BAOBAB_MANAGER_URL"], os.environ["BAOBAB_TENANT"],
                           os.environ["BAOBAB_TOKEN"]), os.environ["BAOBAB_RESULT_SPOOL"])
    worker.deliver_pending()
    while True:
        receipt = worker.poll("%s", run)
        if receipt is None:
            time.sleep(1)
''' % implementation)
