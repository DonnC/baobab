$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/../../..").Path
$env:BAOBAB_AUTOMATION_ENABLED = 'true'
# Local demo identity only. A deployed worker needs its own authenticated account and grant.
$env:JAVA_TOOL_OPTIONS = '-Djdk.net.unixdomain.tmpdir=C:\Windows\Temp -Dbaobab.rpa.browser-demo.principal=developer@baobab.local'
Push-Location $root
try {
    & "$root/baobab-cli/.venv/Scripts/python.exe" -m baobab_cli up --no-setup --timeout 300
    if ($LASTEXITCODE -ne 0) { throw 'Local startup failed' }
} finally { Pop-Location }
