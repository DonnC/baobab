from pathlib import Path
import typer
from rich.console import Console
from baobab_cli.commands.release import command_errors
from baobab_cli.services.workspace import find_root
from baobab_cli.services import ad_settings

app = typer.Typer(help='Configure optional authentication adapters.')
console = Console()

@app.command('configure-ad')
@command_errors
def configure_ad(target: Path | None = typer.Option(None)):
    """Guide an administrator through private AD settings. Makes no directory requests."""
    root, _ = find_root(target)
    path = root / '.baobab' / ad_settings.FILE
    values = ad_settings.read(path)
    values['enabled'] = str(typer.confirm('Enable native AD authentication?', default=values.get('enabled') == 'true')).lower()
    if values['enabled'] == 'true':
        for key, label, default in [('url', 'LDAPS certificate DNS endpoint', 'ldaps://directory.example.org:636'),
                ('base', 'Base DN', 'DC=example,DC=org'), ('bind-user', 'Read-only lookup account', ''),
                ('tenant', 'Workspace', 'default'), ('source', 'Stable identity source', 'ad'),
                ('search-base', 'Search subtree (optional)', ''),
                ('user-filter', 'User filter', '(&(objectClass=user)(!(objectClass=computer))(mail=*))')]:
            values[key] = typer.prompt(label, default=values.get(key, default))
        password = typer.prompt('Lookup password (blank keeps existing)', default='', hide_input=True, show_default=False)
        if password: values['bind-password'] = password
        values['domain-scope'] = 'true'
        values['provision-on-login'] = str(typer.confirm('Create local users after verified AD login?', default=values.get('provision-on-login') == 'true')).lower()
    values['settings-enabled'] = str(typer.confirm('Allow authorized administrators to manage this in Desk?', default=values.get('settings-enabled') == 'true')).lower()
    values['settings-tenant'] = values.get('tenant', 'default')
    ad_settings.save(path, values)
    console.print('Saved private AD configuration. Restart Baobab to apply. Configure the issuing CA in the server trust store.')
