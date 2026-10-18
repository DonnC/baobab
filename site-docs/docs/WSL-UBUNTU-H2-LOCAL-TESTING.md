# My local Baobab deployment test: Ubuntu WSL, Java 17 and H2

> Historical release-specific guide. Fresh installations now start with zero apps: use [the current WSL/Linux guide](FRAMEWORK-ONLY-INSTALLATION.md). Retain this document only when inspecting its older installation.

Already installed? Start with [the everyday Windows/WSL startup guide](LOCAL-STARTUP-WINDOWS-AND-WSL.md).
Inside Ubuntu: `cd "$HOME/baobab-wsl"`, export
`PATH="$HOME/baobab-wsl-cli/bin:$PATH"`, then run `baobab status` and, only if
stopped, `baobab start`. Do not repeat installation to start an existing runtime.

This guide tests the **packaged deployment** locally before moving it to your Linux server. It does not run the source/development stack, install PostgreSQL or require Docker, Maven, Node, Angular CLI, Nginx or systemd.

Use the installer's `--user` mode: Baobab runs as your current Ubuntu user, and the CLI owns its Java process. H2 runs **inside Java** and stores its database on disk. Closing a browser does not stop it; `baobab stop` does. This exercises the compiled framework, Desk, Task app and custom Angular portal together, not PostgreSQL capacity or a complete production disaster-recovery procedure.

## 1. Open the correct Ubuntu installation

In **Windows PowerShell**:

```powershell
wsl --list --verbose
wsl -d Ubuntu
```

Use the actual distribution name if it is not `Ubuntu`. Everything marked `bash` below runs **inside Ubuntu**, not PowerShell. Use your normal Ubuntu user, not a root shell. Keep this terminal open during setup.

```bash
whoami
printf 'Ubuntu home: %s\n' "$HOME"
```

This guide uses `$HOME/baobab-wsl` for the runtime and `$HOME/baobab-wsl-cli` for its isolated CLI. Neither should already exist on a fresh attempt. Keep runtime/database files in Ubuntu's Linux filesystem, not `/mnt/c` or the Windows source checkout.

## 2. Install Java 17 and the small setup prerequisites

```bash
sudo apt-get update
sudo apt-get install -y openjdk-17-jdk-headless python3 python3-venv python3-pip \
  apache2-utils unzip curl iproute2
```

`apache2-utils` supplies `htpasswd` for hashing the two initial passwords. It is not a request to set up an Apache web server. H2 is bundled with Baobab; there is no H2 server/package to install. These commands do not install PostgreSQL.

Select the installed Linux Java 17 explicitly, even if other Java versions exist:

```bash
export JAVA_HOME="$(dpkg -L openjdk-17-jre-headless | sed -n 's#/bin/java$##p' | head -n 1)"
export PATH="$JAVA_HOME/bin:$PATH"
java -version
python3 --version
python3 -c 'import ensurepip, venv; print("Python venv support is available")'
command -v htpasswd
```

Java must report 17, Python must be at least 3.10, and `JAVA_HOME` must point to a Linux directory. Do not reuse Windows `JAVA_HOME` or Windows Python/Java executables from `/mnt/c`. If `JAVA_HOME` is empty or a prerequisite check fails, fix it before setup. Package/Python dependency installation requires working internet access; do not disable TLS verification to bypass proxy/certificate errors.

## 3. Receive the ZIP and copy it into Ubuntu

Use the complete `baobab-linux-wizard-20261009.zip` transfer bundle, not the Git/source ZIP or just `server-release.zip`. The filename below refers to the release in your Windows project:

```bash
export BAOBAB_ZIP="/mnt/c/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/.baobab/packages/baobab-linux-wizard-20261009.zip"
ls -l "$BAOBAB_ZIP"
mkdir -p "$HOME/baobab-downloads"
cp "$BAOBAB_ZIP" "$HOME/baobab-downloads/baobab-linux-wizard-20261009.zip"
```

If you downloaded the ZIP into Windows Downloads instead, set `BAOBAB_ZIP` to `/mnt/c/Users/DEVELOPER/Downloads/baobab-linux-wizard-20261009.zip` before copying. For another Windows user/path or a newer release, substitute the actual location/filename consistently. There is no SSH transfer: Windows files are accessible through `/mnt/c`.

Extract into a **new** directory and check every file:

```bash
export BAOBAB_RELEASE_DIR="$(mktemp -d "$HOME/baobab-release-wsl.XXXXXX")"
unzip "$HOME/baobab-downloads/baobab-linux-wizard-20261009.zip" -d "$BAOBAB_RELEASE_DIR"
cd "$BAOBAB_RELEASE_DIR"
sha256sum --strict --check SHA256SUMS
ls -l server-release.zip task-release.zip cli/ deploy/install.sh
```

All checks must say `OK`. Use a trusted release; included checksums detect corruption, not publisher authenticity. Do not unpack this over an existing runtime. Read the bundled verification notes: previous release checks do not mean your WSL installation has already been exercised.

## 4. Check port 8081 before installing

The current wizard uses port **8081**; it has no `--port` installer option. In Ubuntu:

```bash
ss -ltn '( sport = :8081 )'
```

Only a header/no matching listener means it is free there. Also check **Windows PowerShell in another terminal**:

```powershell
Get-NetTCPConnection -LocalPort 8081 -State Listen -ErrorAction SilentlyContinue
```

If a Windows or Ubuntu Baobab instance already uses 8081, stop that instance through its own CLI/process manager first. Do not kill an unidentified service. A Windows listener can make your browser reach the wrong application even if Ubuntu's own port is free. If you cannot free 8081, do not run the wizard expecting a nonexistent port option; see the explicit port-change section for a prepared runtime.

## 5. Run the one-command local installation

From the extracted release directory, **without sudo**:

```bash
cd "$BAOBAB_RELEASE_DIR"
bash deploy/install.sh --user --prefix "$HOME/baobab-wsl"
```

At the prompts:

- Database: type `h2` or press Enter for the default. No database host/user/password prompt is needed for H2.
- Choose and confirm a password for `admin@baobab.local`.
- Choose and confirm a separate password for `developer@baobab.local`, the editable test/example user.

Passwords must be 12–72 UTF-8 bytes; input is hidden. There are no default human passwords. The wizard installs compiled packages and the CLI, configures local authentication, creates the persistent H2 location, starts Java and checks readiness/Desk/portal routes and anonymous API rejection. A successful run should finish with the local login URL.

This mode creates **no** dedicated Linux service account, systemd service or polkit rule and does not alter Nginx. It creates a proxy snippet, but you do not need to use it for this local test. Never run the root installer afterward over this same runtime.

If setup fails midway, keep the output/files. The wizard refuses to overwrite an existing runtime/CLI; restarting a completed setup means `baobab start`, not running the installer again. Do not delete your database or blindly re-run setup to fix an error.

## 6. Make the CLI convenient and open the system

For this Ubuntu terminal:

```bash
export PATH="$HOME/baobab-wsl-cli/bin:$PATH"
hash -r
command -v baobab
baobab --version
cd "$HOME/baobab-wsl"
baobab status
baobab release status --target "$HOME/baobab-wsl"
baobab logs --lines 100
```

The command path must be your `baobab-wsl-cli/bin/baobab`, not another framework/source CLI. To retain PATH and Java selection, open `nano "$HOME/.bashrc"` and add these lines once:

```bash
export JAVA_HOME="$(dpkg -L openjdk-17-jre-headless | sed -n 's#/bin/java$##p' | head -n 1)"
export PATH="$HOME/baobab-wsl-cli/bin:$JAVA_HOME/bin:$PATH"
```

Then open a new Ubuntu terminal, or run `source "$HOME/.bashrc"` and `hash -r`. Do not duplicate the lines on each test.

In your **Windows browser**, open:

- Desk: `http://localhost:8081/baobab/desk-ui/login`
- Task portal: `http://localhost:8081/baobab/task-portal/`

Normal WSL networking supports Windows-to-Linux localhost access; see [Microsoft's WSL networking guide](https://learn.microsoft.com/en-us/windows/wsl/networking). No Nginx is required for these URLs. Use local test passwords/data only; loopback HTTP is not a configuration for exposing real credentials to a network.

## 7. Verify what matters

In Ubuntu:

```bash
curl --fail http://127.0.0.1:8081/baobab/actuator/health/readiness
curl -i http://127.0.0.1:8081/baobab/api/document/User
```

Expect readiness `UP` and anonymous User API **401**, not public records. In the browser:

1. Log in as admin with your chosen password and confirm system access.
2. Log out and log in as the test user; verify its assigned access, not admin powers.
3. Open the Task portal, create a clearly labelled disposable record and read/edit it from the Desk. Test a portal deep link and permissions; the built Angular portal uses the same running Baobab server/API.
4. If you test uploads, confirm a private file is not accessible anonymously. Do not import sensitive customer/KYC documents for this rehearsal.
5. Stop/start with the CLI, then confirm your record and passwords survive:

```bash
cd "$HOME/baobab-wsl"
baobab stop
baobab start
baobab status
```

The Task example app is installed; do not assume operational demo projects/tasks were seeded. These checks demonstrate your local packaged deployment. They are not a 1,000/10,000-user benchmark or evidence about PostgreSQL performance.

## 8. Where everything lives

| Location under your Ubuntu home | Purpose |
| --- | --- |
| `baobab-wsl/runtime/` | Verified server JAR and compiled Desk |
| `baobab-wsl/baobab-apps/baobab-task/` | Compiled Task app, Angular portal, metadata and migrations |
| `baobab-wsl/.baobab/data/baobab.mv.db` | Persistent H2 database, including documents and local auth infrastructure |
| `baobab-wsl/.baobab/files/` | Default uploaded-file storage |
| `baobab-wsl/.baobab/production.properties` | External runtime configuration |
| `baobab-wsl/.baobab/config/secrets.json` | Restricted launcher configuration; H2's DB password is empty here, not a human login password |
| `baobab-wsl/.baobab/operator.json` | Saved CLI process owner, port and URL prefix |
| `baobab-wsl/.baobab/logs/engine.out.log` | CLI-managed Java logs |
| `baobab-wsl-cli/` | Independent Python venv, secret-aware launcher and command |

The temporary hash-only `local-bootstrap.json` is consumed after credentials initialize. Restart does not reset passwords or erase data. Human credential hashes live in a private DB table, not editable User fields. Keep configuration/secrets and backups private.

For ordinary config changes, edit `nano "$HOME/baobab-wsl/.baobab/production.properties"`, then `baobab restart` from the runtime. Do not edit verified JAR/frontend files. The selected database is a **persistent local evaluation DB**, not an automatically disposable benchmark database.

## 9. Optional: change to a free port on a prepared runtime

This is for an existing runtime, including one whose wizard reached package/config installation but failed to start because 8081 was occupied. Confirm `production.properties`, `config/secrets.json`, the compiled releases and CLI wrapper actually exist first; it is not a way to recover every partial installation.

```bash
export PATH="$HOME/baobab-wsl-cli/bin:$PATH"
cd "$HOME/baobab-wsl"
baobab stop
```

Check that 8085 is free in both Ubuntu and Windows, then edit `production.properties` with nano and change **only** `server.port=8081` to `server.port=8085`. Keep `server.address=127.0.0.1` and `/baobab`. Save and set the matching CLI port:

```bash
baobab runtime configure --manager cli --port 8085 --context-path /baobab
baobab start
baobab release status --target "$HOME/baobab-wsl"
```

Use `http://localhost:8085/baobab/desk-ui/login` and `/baobab/task-portal/` afterward. The unused generated Nginx snippet still points to 8081; update it if you later choose to use a proxy. Do not restart the whole fresh wizard to change a port.

## 10. Stop safely, back up and test again

Before closing/shutting down WSL:

```bash
cd "$HOME/baobab-wsl"
baobab stop
```

Normal CLI mode is not a boot service and does not automatically restart after Windows/WSL shutdown. Start again with `baobab start` from this runtime. Avoid `wsl --shutdown` as your stop command: it interrupts **all** distributions/services, including unrelated work, rather than giving just Baobab a graceful stop.

For an offline snapshot, with Baobab and every H2 user stopped:

```bash
umask 077
mkdir -p "$HOME/baobab-wsl-backups"
export BAOBAB_WSL_SNAPSHOT="$(mktemp -d "$HOME/baobab-wsl-backups/snapshot.XXXXXX")"
tar -C "$HOME" -czf "${BAOBAB_WSL_SNAPSHOT:?Snapshot directory creation failed}/runtime.tgz" baobab-wsl
tar -tzf "$BAOBAB_WSL_SNAPSHOT/runtime.tgz"
```

This covers the runtime, H2 data, files, config and installed app state at this path; retain the release ZIP and CLI wheel too. An archive listing is not a restore test. Never copy a live H2 file as a reliable snapshot.

For a separate fresh attempt, choose a new pair of runtime/CLI paths such as `--prefix "$HOME/baobab-wsl-second"`. Stop the first instance because the wizard still starts on 8081; use the CLI path belonging to the chosen runtime. Keep the original data instead of using broad recursive deletes. Restore rehearsals and Locust tests must have their own DB/files and disabled operational side effects; do not aim destructive tests at this persistent evaluation database.

## Troubleshooting and next step

### Windows cannot reach Java's IPv4-mapped listener

On 8 October 2026, an existing Ubuntu WSL2/NAT installation returned HTTP 200
inside Ubuntu but refused the same connection from Windows. Other WSL services
were forwarded correctly. `ss -ltnp 'sport = :8081'` showed Java bound to
`[::ffff:127.0.0.1]:8081`; Windows had no corresponding localhost relay listener.

For that installation, adding the following line immediately after the shebang
in `$HOME/baobab-wsl-cli/bin/baobab` and restarting **only Baobab** made Java bind
to native IPv4 loopback. This preserves localhost-only access and the existing H2 DB:

```bash
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:+$JAVA_TOOL_OPTIONS }-Djava.net.preferIPv4Stack=true"
```

**CLI compatibility:** the installed 0.1.2 Java-version detector also needed a
targeted fix: it previously read only the first output line, but Java prints
`Picked up JAVA_TOOL_OPTIONS` before its version. The repository detector now
finds the actual `openjdk version`/`java version` line; regression tests cover this.
CLI 0.1.3 contains the fix; the affected installed 0.1.2 CLI was patched as well. Do not apply this JVM setting to
an unpatched old CLI and assume it will start successfully.

Run commands from the runtime directory (or pass its explicit `--target`):

```bash
cd "$HOME/baobab-wsl"
baobab restart
baobab status
curl --fail http://127.0.0.1:8081/baobab/actuator/health/readiness
```

The restart was executed through the installed CLI and Windows HTTP access was
verified after the change. This is a specific connectivity fix, not a load test.
The wrapper customization and installed CLI hotfix are outside verified JAR/app
artifacts; retain the setting when replacing the launcher, and use a future CLI
package containing the version-detector fix (0.1.3 or later). Removing the export line reverses
the JVM setting on the next restart. No firewall or global WSL settings were changed.

See Microsoft's [WSL networking guide](https://learn.microsoft.com/en-us/windows/wsl/networking)
and the [dual-mode localhost relay issue](https://github.com/microsoft/WSL/issues/4851).

- `No Java 17+`: recheck Linux `JAVA_HOME`/PATH and `java -version` in this shell.
- Missing venv or `htpasswd`: finish step 2. Non-root installer mode does not apt-install prerequisites for you.
- Existing-directory refusal: distinguish a completed install from a partial failure; use normal start/update commands or a fresh named runtime, not a reset.
- Ubuntu curl works but Windows browser fails: first rule out a Windows listener on the same port, then check WSL localhost forwarding, VPN/firewall and your WSL networking settings using Microsoft's guide. Do not automatically bind to `0.0.0.0` or expose the H2 console as a workaround.
- Login fails: use the exact two account emails and chosen passwords, check local-auth startup errors and whether the bootstrap file was consumed. Do not expect `developer-secret` or an admin default password here.
- Wrong command/version: run `command -v baobab`, `type -a baobab` and `hash -r`; your WSL installation is separate from Windows CLI installations.

This document was checked against the installer/CLI behavior; it does **not** claim a newly executed full WSL deployment. Once your local acceptance checks pass, use [the server installation/update guide](INSTALLER-AND-UPDATES.md) for the real Linux host's service account, systemd/Nginx and major/sequential upgrades. WSL H2 testing does not replace later PostgreSQL migration/backup/performance testing when that is your target database.
