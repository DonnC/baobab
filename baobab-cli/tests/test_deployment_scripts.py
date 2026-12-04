"""Linux failure-path tests. All installation paths are disposable test fixtures."""
import hashlib
import io
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile


class ServicePolicyTest(unittest.TestCase):
    def test_policy_contains_only_three_exact_service_commands(self):
        repo = Path(__file__).resolve().parents[2]
        script = (repo / 'scripts/install/install-runtime.sh').read_text()
        policy = script.split('<<SUDOERS\n', 1)[1].split('\nSUDOERS', 1)[0]
        # Each site's account may start, stop and restart its own unit, and nothing else.
        self.assertEqual('$account ALL=(root) NOPASSWD: ' + ', '.join(
            '/usr/bin/systemctl --no-ask-password ' + action + ' $unit'
            for action in ('start', 'stop', 'restart')), policy)
        self.assertIn('account=baobab; unit=baobab.service; sudoers=/etc/sudoers.d/baobab-service-control', script)
        self.assertIn('account="baobab-$site"; unit="baobab-$site.service"; sudoers="/etc/sudoers.d/baobab-$site-service-control"', script)
        self.assertIn('[[ "$site" =~ ^[a-z][a-z0-9-]{1,30}$ && "$site" != default ]]', script)
        self.assertNotIn('polkit.addRule', script)
        self.assertIn('SuccessExitStatus=143', script)
        self.assertIn('visudo -c', script)
        self.assertIn('sudo -u "$account" -- sudo -n -l --', script)
        self.assertLess(script.index('sudo -u "$account" -- sudo -n -l --'), script.index('"$entry" start --target'))
        self.assertIn('"$archive/$(basename "$sudoers").sudoers"', script)


class ReplaceTest(unittest.TestCase):
    """`baobab-install.sh --replace`: find every old installation, and remove nothing before every answer is in."""

    def setUp(self):
        self.repo = Path(__file__).resolve().parents[2]
        self.temp = tempfile.TemporaryDirectory(prefix='baobab-replace-test-')
        self.addCleanup(self.temp.cleanup)
        self.server = Path(self.temp.name)

    def make(self, path, content=''):
        target = self.server / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content)

    def discover(self):
        result = subprocess.run([sys.executable, str(self.repo / 'scripts/install/existing-install.py'), '--root', str(self.server)],
                                capture_output=True, text=True, check=True)
        found = {}
        for line in result.stdout.splitlines():
            kind, value = line.split('\t')
            found.setdefault(kind, set()).add(value)
        return found

    def test_finds_every_part_of_an_old_installation_and_nothing_else(self):
        self.make('srv/baobab/.baobab/data/baobab.mv.db')
        self.make('opt/baobab-cli/venv/bin/baobab')
        self.make('usr/local/bin/baobab')
        self.make('etc/sudoers.d/baobab-service-control')
        self.make('etc/polkit-1/rules.d/49-baobab.rules')
        self.make('var/lib/baobab/release/bundle.json')
        self.make('etc/systemd/system/baobab.service',
                  'User=baobab\nWorkingDirectory=/srv/baobab\nExecStart=/opt/baobab-cli/venv/bin/python launch.py\n')
        # A site with a custom runtime path, known from its unit file and the registry.
        self.make('data/erp/.baobab/production.properties')
        self.make('etc/systemd/system/baobab-acme.service', 'User=baobab-acme\nWorkingDirectory=/data/erp\n')
        self.make('etc/baobab/sites/acme.json', '{"prefix": "/data/erp", "unit": "baobab-acme.service"}')
        # Damaged or unrelated entries must never be removed.
        self.make('etc/systemd/system/baobab-bad.service', 'User=root\nWorkingDirectory=/\nExecStart=/usr/venv/bin/python x\n')
        self.make('etc/baobab/sites/bad.json', '{"prefix": "/home", "cli": "/opt"}')
        self.make('srv/other/keep-me')
        self.make('etc/passwd', 'root:x:0:0::/root:/bin/bash\nbaobab:x:998:998::/srv/baobab:/usr/sbin/nologin\n'
                                'baobab-acme:x:997:997::/data/erp:/usr/sbin/nologin\nbaobabfan:x:1000:1000::/home/b:/bin/bash\n')
        found = self.discover()
        self.assertEqual({'baobab.service', 'baobab-acme.service', 'baobab-bad.service'}, found['unit'])
        self.assertEqual({'baobab', 'baobab-acme'}, found['account'])
        self.assertEqual({'/srv/baobab', '/opt/baobab-cli', '/usr/local/bin/baobab', '/etc/sudoers.d/baobab-service-control',
                          '/etc/polkit-1/rules.d/49-baobab.rules', '/var/lib/baobab', '/etc/baobab', '/data/erp',
                          '/etc/systemd/system/baobab.service', '/etc/systemd/system/baobab-acme.service',
                          '/etc/systemd/system/baobab-bad.service'}, found['path'])

    def test_a_clean_server_lists_nothing(self):
        self.make('srv/other/keep-me')
        self.assertEqual({}, self.discover())

    def test_nothing_is_removed_before_every_answer_is_in(self):
        script = (self.repo / 'scripts/install/install-runtime.sh').read_text()
        removal = script.index('&& remove_existing')
        for question in ("read -r -p 'Database:", "test_hash=$(password_hash", 'confirm_replace '):
            self.assertLess(script.index(question), removal, question)
        self.assertLess(script.index('if $check_only; then'), removal)
        self.assertIn('[[ "$answer" == replace ]] || fail \'Nothing was removed.\'', script)
        self.assertLess(removal, script.index('useradd --system'))
        self.assertIn("'deploy/existing-install.py'", (self.repo / 'baobab-cli/src/baobab_cli/services/linux_bundle.py').read_text())


@unittest.skipUnless(sys.platform.startswith('linux'), 'Exercises Linux Bash scripts')
class DeploymentScriptsTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix='baobab-deploy-test-')
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.repo = Path(__file__).resolve().parents[2]
        self.release = self.root / 'release'
        (self.release / 'cli').mkdir(parents=True)
        for name in ('server-release.zip', 'cli/baobab_cli-test.whl'):
            (self.release / name).write_bytes(b'test fixture')
        files = sorted(p for p in self.release.rglob('*') if p.is_file())
        (self.release / 'SHA256SUMS').write_text(''.join(
            f'{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.relative_to(self.release)}\n' for p in files))
        self.bin = self.root / 'bin'
        self.bin.mkdir()
        self.env = dict(os.environ, PATH=f'{self.bin}:' + os.environ['PATH'], TMPDIR=str(self.root))
        self.prefix = self.root / 'installed'

    def executable(self, name, content):
        path = self.bin / name
        path.write_text('#!/usr/bin/env bash\n' + content)
        path.chmod(0o755)

    def run_installer(self, *args, data=''):
        return subprocess.run(['bash', str(self.repo / 'scripts/install/install-runtime.sh'), '--release-dir',
                               str(self.release), '--user', '--prefix', str(self.prefix), *args],
                              input=data, text=True, capture_output=True, env=self.env, timeout=30)

    def test_missing_java_changes_nothing(self):
        self.executable('java', 'exit 1\n')
        result = self.run_installer('--check')
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('[MISSING] Java 17+', result.stdout)
        self.assertFalse(self.prefix.exists())
        self.assertFalse(list(self.root.glob('baobab-install-failed.*')))

    def test_replace_refuses_a_user_mode_install(self):
        result = self.run_installer('--replace', '--check')
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('run it without --site or --user', result.stderr)

    def test_installer_configures_both_datasource_namespaces(self):
        script = (self.repo / 'scripts/install/install-runtime.sh').read_text()
        for namespace in ('spring.datasource', 'baobab.datasource'):
            self.assertIn(namespace + '.url=$jdbc', script)
            self.assertIn(namespace + '.username=$db_user', script)
            self.assertIn(namespace + '.password=\\${BAOBAB_DB_PASSWORD}', script)
            self.assertIn(namespace + '.driver-class-name=$driver', script)
        self.assertNotIn('DATABASE_TO_LOWER=TRUE', script)
        self.assertIn('os.chdir(root)', script)

    def test_existing_installation_not_cleaned(self):
        self.prefix.mkdir()
        marker = self.prefix / 'keep-me'
        marker.write_text('user data')
        result = self.run_installer()
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(marker.read_text(), 'user data')
        self.assertFalse(list(self.root.glob('baobab-install-failed.*')))

    def test_failed_new_runtime_archived_and_paths_freed(self):
        # Stub only generated venv/CLI operations: no network, systemd or actual DB.
        self.executable('java', 'echo \'openjdk version "17.0.20"\' >&2\n')
        self.executable('htpasswd', 'cat >/dev/null; echo ":fixture-hash"\n')
        cli_script = '#!/usr/bin/env bash\nif [[ "$1" == --version ]]; then exit 0; fi\nif [[ "$2" == setup ]]; then mkdir -p "$5/.baobab"; echo retained > "$5/.baobab/evidence"; exit 42; fi\nexit 0\n'
        generator = self.root / 'generate.py'
        generator.write_text('from pathlib import Path\nimport sys\np=Path(sys.argv[1])/"bin"\np.mkdir(parents=True)\n'
                             + f'(p/"baobab").write_text({cli_script!r})\n(p/"baobab").chmod(0o755)\n'
                             + '(p/"python").write_text("#!/usr/bin/env bash\\nexit 0\\n")\n(p/"python").chmod(0o755)\n')
        self.executable('python3', f'if [[ "${{1:-}}" == -c && "$2" == *s.bind* ]]; then exit 0; fi\nif [[ "${{1:-}}" == -m && "${{2:-}}" == venv ]]; then exec "{sys.executable}" "{generator}" "$3"; fi\nexec "{sys.executable}" "$@"\n')
        result = self.run_installer(data='h2\nlong-password-one\nlong-password-one\nlong-password-two\nlong-password-two\n')
        self.assertNotEqual(result.returncode, 0, result.stdout + result.stderr)
        archived = list(self.root.glob('baobab-install-failed.*'))
        self.assertEqual(len(archived), 1, result.stdout + result.stderr)
        self.assertEqual((archived[0] / 'runtime/.baobab/evidence').read_text(), 'retained\n')
        self.assertTrue((archived[0] / 'cli').is_dir())
        self.assertFalse(self.prefix.exists())
        self.assertFalse(Path(str(self.prefix) + '-cli').exists())

    def build(self, files):
        """A baobab-install.sh: the installer script with a release ZIP appended, as release bundle builds it."""
        payload = io.BytesIO()
        with zipfile.ZipFile(payload, 'w') as package:
            for name, data in files.items():
                package.writestr(name, data)
        installer = self.root / 'baobab-install.sh'
        installer.write_bytes((self.repo / 'scripts/install/install.sh').read_bytes().replace(b'\r\n', b'\n') + payload.getvalue())
        return installer

    def run_bundle(self, installer, *args):
        return subprocess.run(['bash', str(installer), *args], capture_output=True, text=True, timeout=15)

    def test_installer_without_an_appended_release_is_refused(self):
        installer = self.root / 'baobab-install.sh'
        installer.write_bytes((self.repo / 'scripts/install/install.sh').read_bytes().replace(b'\r\n', b'\n'))
        result = self.run_bundle(installer)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('incomplete or damaged', result.stderr)

    def test_installer_refuses_a_damaged_file_in_the_release(self):
        script = b'#!/usr/bin/env bash\nexit 0\n'
        installer = self.build({'deploy/install-runtime.sh': script,
                                'SHA256SUMS': ('0' * 64 + '  deploy/install-runtime.sh\n').encode()})
        result = self.run_bundle(installer)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('damaged: deploy/install-runtime.sh', result.stderr)

    def test_installer_validates_runs_and_cleans_staging_on_failure(self):
        script = (b'#!/usr/bin/env bash\n'
                  b'echo "STAGE=$(dirname -- "$(dirname -- "${BASH_SOURCE[0]}")")"\n'
                  b'echo "ARGS=$*"\n'
                  b'exit 37\n')
        installer = self.build({'deploy/install-runtime.sh': script,
                                'SHA256SUMS': (hashlib.sha256(script).hexdigest() + '  deploy/install-runtime.sh\n').encode()})
        result = self.run_bundle(installer, '--port', '8082')
        self.assertEqual(result.returncode, 37, result.stdout + result.stderr)
        stage = next(line.split('=', 1)[1] for line in result.stdout.splitlines() if line.startswith('STAGE='))
        self.assertFalse(Path(stage).exists())
        self.assertIn('--port 8082', result.stdout)

    def test_installer_rejects_traversal(self):
        installer = self.build({'../escaped': b'not allowed', 'SHA256SUMS': b''})
        result = self.run_bundle(installer)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('unsafe path', result.stderr)
