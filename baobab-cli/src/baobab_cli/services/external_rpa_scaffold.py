"""Standalone bots are normal projects, never entries in installed-apps.json."""
import shutil
from pathlib import Path
from baobab_cli import __version__
from baobab_cli.services.app_scaffold import write_text, write_json, slugify, normalize_module_path, init_git_repository
from baobab_cli.services.rpa_scaffold import sdk_sources


def scaffold_external(directory, name, language, package="com.example.bot"):
    if language not in {"java", "python"}: raise ValueError("Choose java or python")
    target = Path(directory).resolve()
    if target.exists(): raise ValueError("Target already exists; no files were changed")
    package = normalize_module_path(package)
    slug = slugify(name)
    sources = sdk_sources() if language == "python" else None
    target.mkdir(parents=True)
    write_text(target / '.gitignore', 'target/\n.venv/\n__pycache__/\n*.egg-info/\n.demo/\n.env*\n')
    descriptor = dict(name=slug, version="0.1.0", start="run",
        nodes={"run":dict(implementation="run",outcomes={"DONE":"done"})},ends=["done"])
    if language == "python":
        write_json(target / 'rpa.json',descriptor)
        sdk = target / 'sdk/python'
        for file in sources.glob('*.py'):
            destination = sdk / 'src/baobab_rpa' / file.name
            destination.parent.mkdir(parents=True,exist_ok=True)
            shutil.copy2(file,destination)
        shutil.copy2(sources.parents[1] / 'pyproject.toml',sdk / 'pyproject.toml')
        write_text(target / 'requirements.txt','-e sdk/python\n-e .\n')
        write_text(target / 'pyproject.toml',f'''[build-system]
requires = ["hatchling>=1.27.0"]
build-backend = "hatchling.build"
[project]
name = "{slug}"
dynamic = ["version"]
requires-python = ">=3.10"
dependencies = ["baobab-rpa-sdk"]
[project.scripts]
run-bot = "bot:main"
[tool.hatch.version]
path = "rpa.json"
pattern = '\"version\":\\s*\"(?P<version>[^\"]+)\"'
[tool.hatch.build.targets.wheel]
packages = ["src/bot"]
[tool.hatch.build.targets.wheel.force-include]
"rpa.json" = "bot/rpa.json"
''')
        write_text(target / 'src/bot/steps.py','''from baobab_rpa import completed

def run(context):
    context.check_control()
    return completed("DONE", {"operationKey":context.operation_key})
''')
        write_text(target / 'src/bot/__init__.py','''import argparse
import os
import time
from pathlib import Path
from baobab_rpa import Client, Worker, Workflow, LocalRunner
from .steps import run

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--managed",action="store_true")
    args=parser.parse_args()
    config=Path.cwd()/"rpa.json"
    workflow=Workflow.load(config if config.exists() else Path(__file__).with_name("rpa.json"))
    if not args.managed:
        local=LocalRunner(workflow,{"run":run},Path.cwd()/".demo/runs")
        print(local.tick()["state"])
        return
    client=Client(os.environ["BAOBAB_MANAGER_URL"],os.environ["BAOBAB_TENANT"],os.environ["BAOBAB_TOKEN"])
    worker=Worker(client,os.environ["BAOBAB_RESULT_SPOOL"],implementations={workflow.implementation("run")})
    while True:
        worker.deliver_pending()
        if worker.poll(workflow.implementation("run"),run) is None: time.sleep(1)
''')
    else:
        write_text(target / 'pom.xml',f'''<project xmlns="http://maven.apache.org/POM/4.0.0">
<modelVersion>4.0.0</modelVersion><groupId>{package}</groupId><artifactId>{slug}</artifactId><version>0.1.0</version>
<properties><maven.compiler.release>17</maven.compiler.release><baobab.rpa.sdk.version>{__version__}</baobab.rpa.sdk.version></properties>
<dependencies><dependency><groupId>com.baobab</groupId><artifactId>baobab-rpa-sdk</artifactId><version>${{baobab.rpa.sdk.version}}</version></dependency></dependencies>
<build><resources><resource><directory>src/main/resources</directory><filtering>true</filtering></resource></resources>
<plugins><plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-compiler-plugin</artifactId><version>3.13.0</version></plugin></plugins></build>
</project>
''')
        descriptor['version']='${project.version}'
        write_json(target / 'src/main/resources/rpa.json',descriptor)
        write_text(target / 'src/main/java' / package.replace('.','/') / 'Bot.java',f'''package {package};

import com.baobab.core.automation.*;
import com.baobab.rpa.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.file.Path;
import java.util.*;

public final class Bot implements AutomationStep {{
    private final WorkflowIdentity identity;
    public Bot(WorkflowIdentity identity) {{ this.identity=identity; }}
    public String implementation() {{ return identity.step("run"); }}
    public StepResult execute(AutomationStepContext context) {{
        context.checkControl();
        return StepResult.completed("DONE",Map.of("operationKey",context.operationKey()));
    }}
    public static void main(String[] args) throws Exception {{
        var config=new ObjectMapper().readTree(Bot.class.getResourceAsStream("/rpa.json"));
        var bot=new Bot(new WorkflowIdentity(config.path("name").asText(),config.path("version").asText()));
        if (!Arrays.asList(args).contains("--managed")) {{
            var context=new AutomationStepContext(Map.of(),Map.of(),Map.of(),UUID.randomUUID()+":run",null,()->{{}},checkpoint->{{}});
            System.out.println(bot.execute(context));
            return;
        }}
        var client=new AutomationClient(URI.create(System.getenv("BAOBAB_MANAGER_URL")),System.getenv("BAOBAB_TENANT"),System.getenv("BAOBAB_TOKEN"));
        var worker=new Worker(client,Path.of(System.getenv("BAOBAB_RESULT_SPOOL")),"Java worker",Set.of(bot.implementation()),Map.of());
        while (true) {{ worker.deliverPending(); if (!worker.poll(bot)) Thread.sleep(1000); }}
    }}
}}
''')
    init_git_repository(target)
    return target
