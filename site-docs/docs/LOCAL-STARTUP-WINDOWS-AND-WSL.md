# Start Baobab locally: Windows development and WSL packaged runtime

These are **two separate installations**, with separate databases, CLIs, logs and
URLs. Do not run the Linux installer over the Windows checkout, reinstall an
existing WSL runtime, or delete a database to fix startup.

| Installation | Run commands in | Desk | Task portal |
| --- | --- | --- | --- |
| Windows source/development | PowerShell, repository root | http://127.0.0.1:4200/login | http://127.0.0.1:8080/task-portal/ |
| Existing WSL packaged installation | Ubuntu, `~/baobab-wsl` | http://localhost:8081/baobab/desk-ui/login | http://localhost:8081/baobab/task-portal/ |

These ports are distinct, so both may run together. A browser tab does not start
Baobab. The private Orbit adapter is not required to start either installation.

## 1. Windows: start the development stack

Open **PowerShell** and enter the source checkout:

```powershell
cd C:\Users\DEVELOPER\Documents\Personal\Personal\Projects\baobab
python baobab.py status
python baobab.py up --no-setup
```

`up --no-setup` is the everyday command after a successful build. It starts the
Java backend and Angular development server; `engine start` alone does not start
Angular and does not select the trusted local profile. Wait for readiness before
opening the Windows Desk URL in the table.

### First setup, missing server JAR, or changed code

On 10 October 2026, startup failed because there was no built server JAR in
`baobab-server/target`. This is not an H2/database error. `--no-setup` intentionally
does not build missing artifacts. Prepare the checkout and then start it:

```powershell
python baobab.py setup local
python baobab.py up --no-setup
```

Alternatively `python baobab.py up` prepares and starts in one command. Java 17,
Node and Python 3.10+ are prerequisites; first preparation needs registry access.
Preparation builds the backend with tests, installs/builds the example Task portal
and prepares Angular. It may take several minutes. Do not launch a second build
while the first is running. If services are running, stop them before rebuilding:

```powershell
python baobab.py down
python baobab.py setup local
python baobab.py up --no-setup
```

### If `python` or the bootstrap launcher is giving trouble

For this already-prepared checkout, call its existing Python environment directly:

```powershell
.\baobab-cli\.venv\Scripts\python.exe baobab-cli/baobab.py status
.\baobab-cli\.venv\Scripts\python.exe baobab-cli/baobab.py up --no-setup
```

This avoids selecting an unrelated global CLI. On a fresh checkout without that
environment, use the root `python baobab.py` bootstrap instead.

### Status, logs and stop

```powershell
python baobab.py status
Get-Content .baobab/logs/build.out.log -Tail 80
Get-Content .baobab/logs/engine.out.log -Tail 80
Get-Content .baobab/logs/desk.out.log -Tail 80
Invoke-RestMethod http://127.0.0.1:8080/actuator/health/readiness
python baobab.py down
```

Missing log files simply mean that phase has not run yet. A healthy status shows
both `running` and `ready` true; readiness should say `UP`. An occupied port error
is not permission to kill its owner. Identify it first:

```powershell
Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
  Where-Object LocalPort -in 8080,4200,8081 |
  Select-Object LocalAddress,LocalPort,OwningProcess
```

Use the owning application's stop command. For a partial Baobab stack, `up
--no-setup` resumes it; use `down` before rebuilding. Do not manually erase process
state to bypass ownership checks. Local H2 data is under `.baobab/local-db/` and
uploads under `.baobab/files/`; `down` preserves these.

Local example login: tenant `default`, `developer@baobab.local` /
`developer-secret` on a newly seeded development installation only. Existing
credentials may differ. Admin has no default development password. These trusted
development ports must not be exposed through a public proxy or tunnel.

## 2. WSL: start the existing packaged installation

Open Ubuntu from **Windows PowerShell**:

```powershell
wsl -d Ubuntu
```

Then run **inside Ubuntu**, as your normal Ubuntu user:

```bash
export PATH="$HOME/baobab-wsl-cli/bin:$PATH"
hash -r
cd "$HOME/baobab-wsl"
command -v baobab
baobab status
```

If status says stopped:

```bash
baobab start
baobab status
curl --fail http://127.0.0.1:8081/baobab/actuator/health/readiness
```

If status already says running and readiness `UP`, **do not start another copy**.
`Runtime is already running` means open the WSL Desk URL, not reinstall. On
10 October 2026 this existing installation was already running and healthy.

The absolute command also works if PATH was not saved:

```bash
cd "$HOME/baobab-wsl"
"$HOME/baobab-wsl-cli/bin/baobab" start
```

Use your chosen installation passwords for `admin@baobab.local` and
`developer@baobab.local`. Do **not** use the Windows development fallback password.
The packaged server hosts the built Desk and Task portal; there is no Angular
development server on 4200 and no Maven/Node build needed to restart it.

### Desk works but the Task portal rejects login

The Task portal pre-fills `developer@baobab.local`; this does not select the account
you used in Desk. Use the **same email, password and tenant** as a successful Desk
login. For example, if Desk was signed in as admin, replace the portal's developer
email with `admin@baobab.local`. Both interfaces call the same authentication API,
but keep separate in-memory sessions; a Desk login does not automatically sign the
portal in. The WSL packaged installation uses your installer-chosen passwords,
not the source-development `developer-secret` fallback.

On 11 October 2026, portal HTML and its `/baobab` mount were reachable and recent
login requests reached `/baobab/api/auth/login` but returned 401. That indicates
credential rejection, not a missing portal route. No password was reset and no
successful portal login is claimed by this diagnostic check. If identical Desk
credentials still fail, capture the portal's displayed error and confirm the Desk
is on the same host/port/tenant; never send passwords or tokens in screenshots.

The existing WSL process had been running since 9 October and no `baobab.service`
was configured. Remaining up after closing a terminal/browser is not evidence of
auto-start. CLI user mode does not configure a boot service; after WSL shuts down,
start this runtime again explicitly.

### Status, logs, restart and stop

```bash
cd "$HOME/baobab-wsl"
baobab status
baobab logs --lines 100
baobab restart
baobab stop
```

These apply to the existing **user-mode, CLI-managed** WSL installation, not a
systemd-managed Linux server. Normal CLI mode does not auto-start after Windows
or WSL shutdown. Use `baobab stop` before shutting WSL down. Never use the installer
again just to start or change config. Its persistent H2 file is
`~/baobab-wsl/.baobab/data/baobab.mv.db`; preserve it and its files/config.

If `baobab` is not found, use the absolute command and save the CLI PATH once in
`~/.bashrc`. If Java is missing/wrong, select the installed **Linux Java 17**, not
a Windows executable on `/mnt/c`. See the detailed WSL guide below for Java/PATH
setup, configuration, backups and the IPv4 localhost-forwarding fix.

If Ubuntu readiness works but Windows cannot reach the login URL, check Windows
port 8081 ownership and WSL localhost forwarding. Do not expose `0.0.0.0` or delete
H2 data as a connectivity workaround. Your existing launcher already carries the
IPv4 fix; retain it when replacing the CLI wrapper.

## Further instructions

### Verified on 10 October 2026

Windows initially failed with a missing server JAR. `setup local` completed with
backend tests and frontend builds, then `up --no-setup` started both services.
CLI status reported the backend and Desk running/ready; the Windows Desk login
and Task portal each returned HTTP 200. Dependency downloads made preparation
slow on this connection; this is not the everyday no-setup startup path.

The existing WSL runtime reported running, readiness `UP` and verified artifacts.
Its packaged Desk login returned HTTP 200 from Windows. It was not reinstalled,
restarted or migrated. These are startup/route checks, not new login, capacity,
backup or restore tests. Both installations were left running.

- [WSL fresh installation and troubleshooting](WSL-UBUNTU-H2-LOCAL-TESTING.md)
- [Authentication and seeded account rules](AUTHENTICATION.md)
- [Linux server installation and updates](INSTALLER-AND-UPDATES.md)

Source preparation/rebuild is not a production update or migration. For an
existing packaged runtime use the documented guarded update procedure, not a
source build or release installer over its database.
