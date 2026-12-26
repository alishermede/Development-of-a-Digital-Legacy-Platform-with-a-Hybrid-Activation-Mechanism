#!/usr/bin/env bash
# Builds the stand mura-e2e-repo from this checkout and starts it. Safe to repeat; the data stays until down.sh.
# shellcheck source=tests/e2e/common.sh
. "$(dirname "${BASH_SOURCE[0]}")/common.sh"
mkdir -p "$STATE"

if [[ ! -f $STATE/stand.env ]]; then
  hex() { openssl rand -hex "$1"; }
  # Invented bots: the tokens have the right form, the bots do not exist.
  cat > "$STATE/stand.env" <<ENV
DL_DB_PASSWORD=$(hex 16)
DL_SERVER_SECRET=$(hex 32)
DL_DEMO_TOKEN=$(hex 32)
DL_DEMO_CLOCK_SPEED=1
DL_TELEGRAM_BOT_USERNAME=mura_e2e_fake_bot
TELEGRAM_BOT_TOKEN=1000000001:FAKE-e2e-main-$(hex 10)
SMS_EMULATOR_BOT_TOKEN=1000000002:FAKE-e2e-smsx-$(hex 10)
SMS_EMULATOR_DROP_RATE=0
ENV
fi

certs=$STATE/certs
if [[ ! -f $certs/truststore.p12 ]]; then
  rm -rf "$certs"
  mkdir -p "$certs"
  (
    cd "$certs" || exit 1
    openssl req -x509 -newkey rsa:2048 -nodes -days 365 -keyout ca.key -out ca.pem \
      -subj "/CN=MURA e2e throwaway CA" -addext "basicConstraints=critical,CA:TRUE" \
      -addext "keyUsage=critical,keyCertSign,cRLSign" 2> /dev/null
    leaf() { # name, subjectAltName
      openssl req -newkey rsa:2048 -nodes -keyout "$1.key" -out "$1.csr" -subj "/CN=MURA e2e $1" 2> /dev/null
      printf 'subjectAltName=%s\nextendedKeyUsage=serverAuth\nbasicConstraints=CA:FALSE\n' "$2" > "$1.ext"
      openssl x509 -req -in "$1.csr" -CA ca.pem -CAkey ca.key -CAcreateserial -days 365 -out "$1.pem" \
        -extfile "$1.ext" 2> /dev/null
      rm "$1.csr" "$1.ext"
    }
    leaf telegram "DNS:api.telegram.org"
    leaf web "IP:127.0.0.1,DNS:localhost"
    rm ca.key
  )
  # The backend trusts this CA and no other, so it could not finish TLS with the real api.telegram.org either.
  docker run --rm --network none -v "$certs:/certs" eclipse-temurin:21-jre keytool -importcert -noprompt \
    -alias e2e -file /certs/ca.pem -keystore /certs/truststore.p12 -storetype PKCS12 -storepass changeit \
    > /dev/null 2>&1 || die "no truststore for the backend"
fi

# In a git worktree .git is a file that points outside the build context, and the build of the backend fails on
# it. Then the same Dockerfile is used with a context that has no .git; /health shows the project version.
if [[ -f $REPO/.git ]]; then
  cp "$REPO/src/backend/Dockerfile" "$STATE/backend.Dockerfile"
  grep -v '^!\.git' "$REPO/src/backend/Dockerfile.dockerignore" > "$STATE/backend.Dockerfile.dockerignore"
  export E2E_BACKEND_DOCKERFILE=$STATE/backend.Dockerfile
fi

[[ $("${compose[@]}" config) == "name: $PROJECT"$'\n'* ]] || die "the Compose project is not $PROJECT"
"${compose[@]}" up --detach --build --wait --wait-timeout 300 > "$STATE/up.log" 2>&1 || {
  tail -40 "$STATE/up.log" >&2
  die "see $STATE/up.log"
}

# Isolation: the backend resolves api.telegram.org only to the fake one, and has no way out.
fake=$(docker inspect "$PROJECT-telegram-1" \
  --format "{{(index .NetworkSettings.Networks \"${PROJECT}_default\").IPAddress}}")
seen=$("${compose[@]}" exec -T backend getent hosts api.telegram.org | awk '{print $1}')
[[ -n $fake && $seen == "$fake" ]] || die "api.telegram.org is '$seen' in the backend, not the fake '$fake'"
if "${compose[@]}" exec -T backend curl -sk -m 4 -o /dev/null https://1.1.1.1; then
  die "the backend reaches the internet"
fi

for url in https://127.0.0.1:18188/mini https://127.0.0.1:18188/api/v1/health \
  http://127.0.0.1:18125/api/v1/messages http://127.0.0.1:18190/health; do
  [[ $(curl -sk -m 10 -o /dev/null -w '%{http_code}' "$url") == 200 ]] || die "$url does not answer 200"
done
for _ in $(seq 40); do
  bots=$(curl -s http://127.0.0.1:18190/health)
  [[ $bots == *'"polling":["main","sms"]'* ]] && break
  sleep 1
done
[[ $bots == *'"polling":["main","sms"]'* ]] || die "the bots do not poll the fake Telegram: $bots"
echo "OK: https://127.0.0.1:18188, Mailpit http://127.0.0.1:18125, fake Telegram http://127.0.0.1:18190"
