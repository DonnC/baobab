# Install and update Baobab

Use [framework installation](FRAMEWORK-ONLY-INSTALLATION.md) for the complete received-ZIP procedure, Linux prerequisites, optional WSL/H2 testing, service control, Nginx and recovery from failed setup. Core starts without custom apps. The old bundled-Task and in-place resume instructions have been removed.

## Fresh installation

Receive these three trusted files together:

- `baobab-install-20261020.sh`
- `baobab-linux-wizard-20261020.zip`
- `baobab-linux-wizard-20261020.zip.sha256`

From that directory on Linux:

```bash
sudo bash baobab-install-20261020.sh ./baobab-linux-wizard-20261020.zip --check
sudo bash baobab-install-20261020.sh ./baobab-linux-wizard-20261020.zip
```

The installer checks tools and never installs OS packages. Missing Java, Python or PostgreSQL prerequisites must be installed by your administrator. It creates the non-login service account and isolated CLI, prompts for the database and two initial passwords, and starts the compiled framework. Service control uses exact sudo permissions, not Polkit JavaScript rules.

For WSL, use the same files with `--user --prefix "$HOME/baobab-wsl"`, without sudo. This mode uses CLI-managed processes and does not create a service or sudo policy. Start an existing installation with its CLI; never rerun fresh setup over it.

## Failed installation

Keep the private recovery archive printed by the installer. Caught failures stop and archive newly created resources and remove their new account only when safe. PostgreSQL data is not rolled back. An incomplete cleanup, nonempty database or previously booted runtime needs inspection and matched recovery, not manual deletion to bypass setup checks.

The [failed-install section](FRAMEWORK-ONLY-INSTALLATION.md#previous-failed-server-installation) distinguishes the 20261018 Ubuntu service-authorization failure from the original 20261009 JAR-path failure. The retired `--resume-20261009` shortcut is not supported.

## Update the framework only

Follow [guarded upgrades](DATA-SAFE-UPGRADES.md): record the installed identity, obtain the publisher's exact supported transition contract, pause all writers, prepare a matched backup, rehearse on a separate PostgreSQL database, apply and accept. Existing apps and their data remain part of the comparison. Do not replace the JAR manually or run the fresh installer again.

Major versions do not imply a supported leap. Apply and verify each required sequential transition independently. H2 existing-version replacement and destructive/data-transforming transitions remain blocked by the current upgrade implementation.

## Update a custom app

Receive its compiled app ZIP and trusted checksum separately. A new app uses `baobab app install`; an already installed app uses the reviewed upgrade contract and rehearsal path, not another fresh install. See [custom app management](CUSTOM-APP-MANAGEMENT.md) for installation, backup, deactivation, removal, reactivation and recovery.

## Update a custom portal

Build and publish the owning app ZIP containing the new frontend build. Use the app upgrade procedure; do not copy loose JavaScript files over a checksummed runtime. Rehearse the portal with the supported framework, app API and document definitions before acceptance.

## Update the CLI

Keep the old wheel and dependency versions in a private backup. With no CLI operation running, install a reviewed compatible wheel into the root-owned `/opt/baobab-cli/venv`, then restore read permissions and inspect its version:

```bash
sudo /opt/baobab-cli/venv/bin/python -m pip install /absolute/path/baobab_cli-0.1.7-py3-none-any.whl
sudo chmod -R a+rX /opt/baobab-cli
baobab --version
baobab status
```

Pip replacement is not atomic; recovery requires the previous wheel and dependencies. A CLI update does not migrate the database, change the framework JAR or install service authorization. Do not use it as a substitute for repairing an existing host's OS policy under administrator review.

CLI 0.1.7 fixes PostgreSQL 14 probe output and isolates rehearsal process ownership from the live systemd configuration. Existing 0.1.6 installations need only this CLI update before retrying the confirmed early probe failure; see [the exact procedure](FRAMEWORK-ONLY-INSTALLATION.md#update-cli-016-after-the-postgresql-14-probe-failure).

## Configuration and media

The managed runtime properties and private secrets remain external to the JAR. Review changes, then use `baobab restart`. Preserve properties, secrets, app artifacts, database and uploaded files together in a matched backup. See [Nginx prefix deployment](NGINX-PREFIX-DEPLOYMENT.md) for proxying API, Desk, portals, private files and WebSockets without exposing uploads directly.
