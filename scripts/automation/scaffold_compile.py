"""Compile all generated Java configurations and build the generated Python worker wheel."""
import os
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

from baobab_cli.services.app_scaffold import scaffold_app
from baobab_cli.services.external_rpa_scaffold import scaffold_external
from baobab_cli.services.workspace import Workspace

root = Path(__file__).resolve().parents[2]
report = root / 'baobab-core/target/surefire-reports/TEST-com.baobab.core.automation.AutomationEngineTest.xml'
properties = {item.attrib['name']: item.attrib.get('value', '') for item in ET.parse(report).findall('./properties/property')}
classpath = properties['java.class.path']
jdks = list((root / '.tools/jdk').glob('*/bin/javac.exe' if os.name == 'nt' else '*/bin/javac'))
javac = str(jdks[0]) if jdks else shutil.which('javac')
assert javac, 'JDK 25 is required: the server classes need it'

with tempfile.TemporaryDirectory(prefix='baobab-rpa-scaffold-') as temp:
    folder = Path(temp).resolve()
    workspace = Workspace(folder, folder / 'baobab-apps', root / 'baobab-core', root / 'baobab-server',
                          root / 'mvnw', folder / '.baobab', folder / '.baobab/state', folder / '.baobab/backups', folder / '.baobab/files')
    workspace.apps_dir.mkdir()
    compiled, configurations = [], []
    for language in ('java', 'secondjava'):
        app = scaffold_app(workspace, f'Compile {language}', 'Synthetic RPA fixture', f'com.example.{language}bot', rpa='java')
        classes = app.module_dir / 'target/classes'
        classes.mkdir(parents=True)
        shutil.copy2(app.module_dir / 'src/main/resources/baobab-app.json',classes / 'baobab-app.json')
        sources = [str(file) for file in (app.module_dir / 'src/main/java').rglob('*.java')]
        result = subprocess.run([javac, '--release', '17', '-cp', classpath, '-d', str(classes), *sources], capture_output=True, text=True, timeout=60)
        assert result.returncode == 0, result.stdout + result.stderr
        assert list(classes.rglob('BotConfiguration.class'))
        compiled.append(str(classes))
        configurations.append(f'com.example.{language}bot.automation.BotConfiguration')
        print(f'{language}: generated native Java compiled', flush=True)
    external = scaffold_external(folder / 'external-python','Compile Python','python')
    built = subprocess.run([sys.executable,'-m','pip','wheel','--no-deps','--wheel-dir',str(folder/'wheels'),str(external)],capture_output=True,text=True,timeout=120)
    assert built.returncode == 0, built.stdout+built.stderr
    assert list((folder/'wheels').glob('compile_python-*.whl'))
    external_java = scaffold_external(folder/'external-java','Compile External Java','java','com.example.externalbot')
    sources = [str(file) for file in (external_java/'src/main/java').rglob('*.java')]
    external_classes=folder/'external-classes'; external_classes.mkdir()
    result=subprocess.run([javac,'--release','17','-cp',classpath,'-d',str(external_classes),*sources],capture_output=True,text=True,timeout=60)
    assert result.returncode == 0,result.stdout+result.stderr
    proof = folder / 'context-proof'
    proof.mkdir()
    combined = os.pathsep.join([classpath, *compiled, str(proof)])
    built = subprocess.run([javac, '--release', '17', '-cp', combined, '-d', str(proof), str(root / 'scripts/automation/ScaffoldContextCheck.java')], capture_output=True, text=True, timeout=60)
    assert built.returncode == 0, built.stdout + built.stderr
    java = str(Path(javac).with_name('java.exe' if os.name == 'nt' else 'java'))
    verified = subprocess.run([java, '-cp', combined, 'ScaffoldContextCheck', *configurations], capture_output=True, text=True, timeout=60)
    assert verified.returncode == 0, verified.stdout + verified.stderr
    print('Two native apps coexist; standalone Java compiled; standalone Python wheel built', flush=True)
