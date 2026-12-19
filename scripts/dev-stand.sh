#!/usr/bin/env bash
# Development stand (DIP-40): starts the system in Docker, opens it over HTTPS for phones and Telegram, and
# points the menu button of your own test bot at the Mini App.
#   scripts/dev-stand.sh up [--demo] [--tunnel funnel|quick|none]
#   scripts/dev-stand.sh down
# --tunnel funnel (default): Tailscale Funnel, a permanent https://<machine>.<tailnet>.ts.net; needs the
#   Tailscale client. quick: a Cloudflare quick tunnel, a new https://<random>.trycloudflare.com at every start,
#   no account. none: only http://127.0.0.1:8088 on this machine.
# --demo: the demo clock (1 day = 10 seconds, or DL_DEMO_CLOCK_SPEED from .env)
# and the owner's clock on /clock, compose.demo.yaml.
# Values come from the environment or from .env in the repository root (config/.env.example). Guide:
# scripts/README.md.
set -euo pipefail
cd "$(dirname "$0")/.."

port=8088
menu_text=MURA

die() { echo "ERROR: $*" >&2; exit 1; }
usage() { sed -n '4,5p' "$0" | sed 's/^# //' >&2; exit 2; }
# jq from the PATH, or from its official image when it is not installed (Docker is needed anyway).
command -v jq > /dev/null 2>&1 || jq() { docker run --rm -i ghcr.io/jqlang/jq:1.8.2 "$@"; }
# HTTP status of a request; 000 when there is no answer.
status() { curl -s -o /dev/null --max-time 10 -w '%{http_code}' "$@" || true; }
# A value from the environment or else from .env, without quotes and carriage returns; empty when there is none.
env_value() {
  if [[ -n ${!1:-} ]]; then echo "${!1}"; return 0; fi
  [[ -f .env ]] || return 0
  sed -n "s/^$1=//p" .env | tail -n 1 | tr -d '\r' | sed -e 's/^"\(.*\)"$/\1/' -e "s/^'\(.*\)'$/\1/"
}

command=${1:-}
[[ $# -gt 0 ]] && shift
demo=false
tunnel=funnel
while [[ $# -gt 0 ]]; do
  case $1 in
    --demo) demo=true ;;
    --tunnel) [[ $# -ge 2 ]] || usage; tunnel=$2; shift ;;
    --tunnel=*) tunnel=${1#--tunnel=} ;;
    *) usage ;;
  esac
  shift
done
[[ $tunnel =~ ^(funnel|quick|none)$ ]] || usage

files=(-f compose.yaml)
$demo && files+=(-f compose.demo.yaml)
files+=(-f compose.stand.yaml)
compose=(docker compose "${files[@]}" --profile quick-tunnel)

# Turns Funnel off, but only when it points at this stand: Funnel on another port is left alone.
close_funnel() {
  command -v tailscale > /dev/null 2>&1 || return 0
  local funnels
  funnels=$(tailscale funnel status 2>/dev/null || true)
  if [[ $funnels == *"127.0.0.1:$port"* ]]; then
    echo "Turning Tailscale Funnel off"
    tailscale funnel --https=443 off
  fi
}

open_funnel() {
  echo "Opening Tailscale Funnel: https port 443 to 127.0.0.1:$port. The first time, Tailscale asks you to approve"
  echo "Funnel in the browser."
  tailscale funnel --bg --https=443 "$port"
  local name
  name=$(tailscale status --json | jq -r '.Self.DNSName')
  [[ -n $name && $name != null ]] || die "Tailscale did not give the name of this machine: tailscale status"
  url="https://${name%.}"
}

open_quick_tunnel() {
  echo "Opening a Cloudflare quick tunnel"
  "${compose[@]}" up --detach tunnel
  local logs=""
  for _ in $(seq 60); do
    logs=$("${compose[@]}" logs tunnel 2>&1 || true)
    [[ $logs == *"Registered tunnel connection"* ]] && break
    sleep 1
  done
  url=$(grep -oE 'https://[a-z0-9]+(-[a-z0-9]+)+\.trycloudflare\.com' <<< "$logs" | tail -n 1 || true)
  [[ -n $url ]] || die "The quick tunnel gave no address; see docker compose logs tunnel"
  # A name that is looked up before Cloudflare publishes it stays "unknown" in the DNS cache of this network for
  # a while, so the first lookup waits until the tunnel is registered and a few seconds more.
  sleep 5
}

# Login and registration accept only the Origin of the web application, and emails link to its first address
# (DIP-38), so the backend restarts with the public address; the local one stays allowed.
use_public_origin() {
  echo "Restarting the backend with the public address"
  DL_WEB_ORIGINS="$url,http://127.0.0.1:$port" "${compose[@]}" up --detach --wait --wait-timeout 300 backend
}

check_public() {
  echo "Checking $url"
  local code=000
  for _ in $(seq 12); do
    code=$(status "$url/api/v1/health")
    [[ $code == 200 ]] && break
    sleep 5
  done
  [[ $code == 200 ]] || die "$url/api/v1/health answers $code. If this network's DNS does not know the name yet, wait a minute and open the address on the phone anyway."
  [[ $(status "$url/api/v1/dev/clock") == 404 ]] \
    || die "/api/v1/dev/clock is not 404 through the tunnel. Stop the stand: scripts/dev-stand.sh down"
}

# Bot API call; the token goes to curl through stdin, so it is not on the command line of any process.
telegram() {
  printf 'url = "https://api.telegram.org/bot%s/%s"\n' "$token" "$1" \
    | curl -sS --max-time 20 --config - -H 'Content-Type: application/json' --data "$2"
}

set_menu_button() {
  token=$(env_value TELEGRAM_BOT_TOKEN)
  if [[ -z $token || $token == changeme ]]; then
    echo "TELEGRAM_BOT_TOKEN is not set in .env, so the bot's menu button is left as it is."
    bot=""
    return 0
  fi
  local answer body
  answer=$(telegram getMe '{}')
  [[ $answer == *'"ok":true'* ]] || die "Telegram does not accept TELEGRAM_BOT_TOKEN: $answer"
  bot=$(jq -r '.result.username' <<< "$answer")
  links=$(env_value DL_TELEGRAM_BOT_USERNAME)
  [[ ${links,,} == "${bot,,}" ]] \
    || echo "Warning: invitation links open @$links (DL_TELEGRAM_BOT_USERNAME), but TELEGRAM_BOT_TOKEN is the token of @$bot."
  body=$(jq -n -c --arg text "$menu_text" --arg url "$url/mini" \
    '{menu_button: {type: "web_app", text: $text, web_app: {url: $url}}}')
  answer=$(telegram setChatMenuButton "$body")
  [[ $answer == *'"ok":true'* ]] || die "Telegram did not change the menu button of @$bot: $answer"
}

up() {
  [[ -f .env ]] || die "No .env in the repository root: cp config/.env.example .env, then fill it in"
  if [[ $tunnel == funnel ]] && ! command -v tailscale > /dev/null 2>&1; then
    die "The Tailscale client is not installed (https://tailscale.com/download). Or use --tunnel quick"
  fi
  echo "Starting the system in Docker; the first build takes a few minutes"
  "${compose[@]}" up --detach --build --wait --wait-timeout 300 postgres mailpit backend web
  [[ $(status "http://127.0.0.1:$port/api/v1/health") == 200 ]] || die "http://127.0.0.1:$port does not answer"
  # One way in at a time.
  [[ $tunnel == quick ]] || "${compose[@]}" rm --stop --force tunnel > /dev/null 2>&1 || true
  [[ $tunnel == funnel ]] || close_funnel
  case $tunnel in
    funnel) open_funnel ;;
    quick) open_quick_tunnel ;;
    none) url=http://127.0.0.1:$port ;;
  esac
  bot=""
  if [[ $tunnel != none ]]; then
    use_public_origin
    check_public
    set_menu_button
  fi

  echo
  echo "The stand is up."
  echo "  Owner cabinet:  $url/"
  if [[ -n $bot ]]; then
    echo "  Mini App:       $url/mini, the menu button of @$bot"
  else
    echo "  Mini App:       $url/mini"
  fi
  $demo && echo "  Owner's clock:  $url/clock, after logging in to the cabinet"
  echo "Only on this machine:"
  echo "  Mailpit:        http://127.0.0.1:8025"
  echo "  Backend:        http://127.0.0.1:8080"
  $demo && echo "  Demo clock:     http://127.0.0.1:8081/api/v1/dev/clock with the header X-DL-Demo-Token"
  [[ $tunnel == none ]] || echo "The address is public while the stand runs. Stop it: scripts/dev-stand.sh down"
}

down() {
  close_funnel
  docker compose -f compose.yaml -f compose.stand.yaml --profile quick-tunnel down --remove-orphans
}

case $command in
  up) up ;;
  down) down ;;
  *) usage ;;
esac
