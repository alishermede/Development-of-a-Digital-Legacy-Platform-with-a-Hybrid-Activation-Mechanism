<#
Development stand (DIP-40) for Windows PowerShell 5.1 and later: starts the system in Docker, opens it over
HTTPS for phones and Telegram, and points the menu button of your own test bot at the Mini App. The same as
scripts/dev-stand.sh.
  powershell -ExecutionPolicy Bypass -File scripts\dev-stand.ps1 up [-Demo] [-Tunnel funnel|quick|none]
  powershell -ExecutionPolicy Bypass -File scripts\dev-stand.ps1 down
-Tunnel funnel (default): Tailscale Funnel, a permanent https://<machine>.<tailnet>.ts.net; needs the Tailscale
client. quick: a Cloudflare quick tunnel, a new https://<random>.trycloudflare.com at every start, no account.
none: only http://127.0.0.1:8088 on this machine. -Demo: the demo clock (1 day = 10 seconds, or DL_DEMO_CLOCK_SPEED from .env)
and the owner's clock on /clock.
Values come from the environment or from .env in the repository root (config/.env.example). Guide:
scripts/README.md.
#>
param(
    [Parameter(Mandatory = $true, Position = 0)][ValidateSet('up', 'down')][string]$Command,
    [switch]$Demo,
    [ValidateSet('funnel', 'quick', 'none')][string]$Tunnel = 'funnel'
)
# Native programs report failures through $LASTEXITCODE, which is checked after each call. With 'Stop',
# Windows PowerShell 5.1 would treat their progress output on stderr as an error.
$ErrorActionPreference = 'Continue'
Set-Location (Split-Path -Parent $PSScriptRoot) -ErrorAction Stop
# Windows PowerShell 5.1 may not offer TLS 1.2 by default; the Bot API needs it.
[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12

$Port = 8088
$MenuText = 'MURA'
$Files = @('-f', 'compose.yaml')
if ($Demo) { $Files += @('-f', 'compose.demo.yaml') }
$Files += @('-f', 'compose.stand.yaml', '--profile', 'quick-tunnel')

function Exit-Stand([string]$Message) {
    Write-Host "ERROR: $Message" -ForegroundColor Red
    exit 1
}

# A value from the environment or else from .env, without quotes; empty when there is none.
function Get-StandValue([string]$Name) {
    $value = [Environment]::GetEnvironmentVariable($Name)
    if ($value) { return $value }
    if (-not (Test-Path .env)) { return '' }
    $line = Get-Content .env | Where-Object { $_ -match "^$Name=" } | Select-Object -Last 1
    if (-not $line) { return '' }
    return ($line.Substring($Name.Length + 1).Trim() -replace '^"(.*)"$', '$1' -replace "^'(.*)'$", '$1')
}

function Invoke-Compose {
    & docker compose @Files @args | Out-Host
    if ($LASTEXITCODE -ne 0) { Exit-Stand "docker compose $args failed" }
}

# HTTP status of a request; 000 when there is no answer. curl.exe comes with Windows 10 and 11.
function Get-HttpStatus([string]$Url) {
    $code = & curl.exe -s -o NUL --max-time 10 -w '%{http_code}' $Url
    if (-not $code) { return '000' }
    return $code
}

function Test-Tailscale { return [bool](Get-Command tailscale -ErrorAction SilentlyContinue) }

# Turns Funnel off, but only when it points at this stand: Funnel on another port is left alone.
function Close-Funnel {
    if (-not (Test-Tailscale)) { return }
    $funnels = (& tailscale funnel status 2>$null) -join "`n"
    if ($funnels -like "*127.0.0.1:$Port*") {
        Write-Host 'Turning Tailscale Funnel off'
        & tailscale funnel --https=443 off | Out-Host
    }
}

function Open-Funnel {
    Write-Host "Opening Tailscale Funnel: https port 443 to 127.0.0.1:$Port. The first time, Tailscale asks you to"
    Write-Host 'approve Funnel in the browser.'
    & tailscale funnel --bg --https=443 $Port | Out-Host
    if ($LASTEXITCODE -ne 0) { Exit-Stand 'tailscale funnel failed' }
    $status = (& tailscale status --json) -join "`n" | ConvertFrom-Json -ErrorAction Stop
    $name = $status.Self.DNSName
    if (-not $name) { Exit-Stand 'Tailscale did not give the name of this machine: tailscale status' }
    return 'https://' + $name.TrimEnd('.')
}

function Open-QuickTunnel {
    Write-Host 'Opening a Cloudflare quick tunnel'
    Invoke-Compose up --detach tunnel
    $logs = ''
    for ($i = 0; $i -lt 60; $i++) {
        $logs = (& docker compose @Files logs tunnel 2>$null) -join "`n"
        if ($logs -like '*Registered tunnel connection*') { break }
        Start-Sleep -Seconds 1
    }
    $found = [regex]::Matches($logs, 'https://[a-z0-9]+(-[a-z0-9]+)+\.trycloudflare\.com')
    if ($found.Count -eq 0) { Exit-Stand 'The quick tunnel gave no address; see docker compose logs tunnel' }
    # A name that is looked up before Cloudflare publishes it stays "unknown" in the DNS cache of this network
    # for a while, so the first lookup waits until the tunnel is registered and a few seconds more.
    Start-Sleep -Seconds 5
    return $found[$found.Count - 1].Value
}

function Test-Public([string]$Url) {
    Write-Host "Checking $Url"
    $code = '000'
    for ($i = 0; $i -lt 12; $i++) {
        $code = Get-HttpStatus "$Url/api/v1/health"
        if ($code -eq '200') { break }
        Start-Sleep -Seconds 5
    }
    if ($code -ne '200') {
        Exit-Stand "$Url/api/v1/health answers $code. If this network's DNS does not know the name yet, wait a minute and open the address on the phone anyway."
    }
    if ((Get-HttpStatus "$Url/api/v1/dev/clock") -ne '404') {
        Exit-Stand '/api/v1/dev/clock is not 404 through the tunnel. Stop the stand: scripts\dev-stand.ps1 down'
    }
}

# Bot API call. The token stays inside this process; the error text of Telegram never contains it.
function Invoke-Telegram([string]$Token, [string]$Method, [string]$Body) {
    try {
        return Invoke-RestMethod -Method Post -Uri "https://api.telegram.org/bot$Token/$Method" `
            -ContentType 'application/json' -Body $Body -TimeoutSec 20 -ErrorAction Stop
    } catch {
        $detail = if ($_.ErrorDetails) { $_.ErrorDetails.Message } else { $_.Exception.Message -replace [regex]::Escape($Token), '<token>' }
        Exit-Stand "Telegram refused $($Method): $detail"
    }
}

# Returns the bot's username, or an empty string when there is no token.
function Set-MenuButton([string]$Url) {
    $token = Get-StandValue 'TELEGRAM_BOT_TOKEN'
    if (-not $token -or $token -eq 'changeme') {
        Write-Host "TELEGRAM_BOT_TOKEN is not set in .env, so the bot's menu button is left as it is."
        return ''
    }
    $bot = (Invoke-Telegram $token 'getMe' '{}').result.username
    $links = Get-StandValue 'DL_TELEGRAM_BOT_USERNAME'
    if ($links -ne $bot) {
        Write-Host "Warning: invitation links open @$links (DL_TELEGRAM_BOT_USERNAME), but TELEGRAM_BOT_TOKEN is the token of @$bot."
    }
    $body = @{ menu_button = @{ type = 'web_app'; text = $MenuText; web_app = @{ url = "$Url/mini" } } } |
        ConvertTo-Json -Depth 4 -Compress
    $null = Invoke-Telegram $token 'setChatMenuButton' $body
    return $bot
}

function Start-Stand {
    if (-not (Test-Path .env)) { Exit-Stand 'No .env in the repository root: copy config\.env.example to .env, then fill it in' }
    if ($Tunnel -eq 'funnel' -and -not (Test-Tailscale)) {
        Exit-Stand 'The Tailscale client is not installed (https://tailscale.com/download). Or use -Tunnel quick'
    }
    Write-Host 'Starting the system in Docker; the first build takes a few minutes'
    Invoke-Compose up --detach --build --wait --wait-timeout 300 postgres mailpit backend web
    if ((Get-HttpStatus "http://127.0.0.1:$Port/api/v1/health") -ne '200') { Exit-Stand "http://127.0.0.1:$Port does not answer" }
    # One way in at a time.
    if ($Tunnel -ne 'quick') { & docker compose @Files rm --stop --force tunnel 2>$null | Out-Null }
    if ($Tunnel -ne 'funnel') { Close-Funnel }
    switch ($Tunnel) {
        'funnel' { $url = Open-Funnel }
        'quick' { $url = Open-QuickTunnel }
        'none' { $url = "http://127.0.0.1:$Port" }
    }
    $bot = ''
    if ($Tunnel -ne 'none') {
        # Login and registration accept only the Origin of the web application, and emails link to its first
        # address (DIP-38), so the backend restarts with the public address; the local one stays allowed.
        Write-Host 'Restarting the backend with the public address'
        $env:DL_WEB_ORIGINS = "$url,http://127.0.0.1:$Port"
        try { Invoke-Compose up --detach --wait --wait-timeout 300 backend } finally { Remove-Item Env:DL_WEB_ORIGINS }
        Test-Public $url
        $bot = Set-MenuButton $url
    }

    Write-Host ''
    Write-Host 'The stand is up.'
    Write-Host "  Owner cabinet:  $url/"
    if ($bot) { Write-Host "  Mini App:       $url/mini, the menu button of @$bot" } else { Write-Host "  Mini App:       $url/mini" }
    if ($Demo) { Write-Host "  Owner's clock:  $url/clock, after logging in to the cabinet" }
    Write-Host 'Only on this machine:'
    Write-Host '  Mailpit:        http://127.0.0.1:8025'
    Write-Host '  Backend:        http://127.0.0.1:8080'
    if ($Demo) { Write-Host '  Demo clock:     http://127.0.0.1:8081/api/v1/dev/clock with the header X-DL-Demo-Token' }
    if ($Tunnel -ne 'none') { Write-Host 'The address is public while the stand runs. Stop it: scripts\dev-stand.ps1 down' }
}

function Stop-Stand {
    Close-Funnel
    & docker compose -f compose.yaml -f compose.stand.yaml --profile quick-tunnel down --remove-orphans | Out-Host
    if ($LASTEXITCODE -ne 0) { Exit-Stand 'docker compose down failed' }
}

switch ($Command) {
    'up' { Start-Stand }
    'down' { Stop-Stand }
}
