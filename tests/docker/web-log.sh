#!/usr/bin/env bash
# The log of the web server holds no secret of a request (NFR-SEC-07, T-29). Caddy writes the whole request, with its
# headers and address, when an answer breaks off or the backend does not answer. Run: bash tests/docker/web-log.sh
# Needs Docker only: the Caddyfile in the image of deploy/web/Dockerfile, with a stand-in for the backend.
set -euo pipefail
export MSYS_NO_PATHCONV=1
root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && (pwd -W 2> /dev/null || pwd))
image=$(sed -n 's/^FROM \(caddy:.*\)$/\1/p' "$root/deploy/web/Dockerfile")
name=mura-web-log-test
token=probe-token-0123456789-0123456789-0123456789
cleanup() {
  docker rm --force "$name-web" "$name-backend" > /dev/null 2>&1 || true
  docker network rm "$name" > /dev/null 2>&1 || true
}
trap cleanup EXIT
cleanup
docker network create "$name" > /dev/null
# The stand-in promises a long answer, sets a cookie and breaks off.
docker run --detach --name "$name-backend" --network "$name" --network-alias backend node:22-alpine node -e '
  require("node:http").createServer((request, response) => {
    response.writeHead(200, { "Content-Length": 1000000, "Set-Cookie": "DL_SESSION=probe-set-cookie" });
    response.write("x".repeat(1000));
    setTimeout(() => response.socket.destroy(), 100);
  }).listen(8080, () => console.log("ready"));' > /dev/null
docker run --detach --name "$name-web" --network "$name" --publish 127.0.0.1::8088 \
  --volume "$root/deploy/web/Caddyfile:/etc/caddy/Caddyfile:ro" "$image" > /dev/null
address=$(docker port "$name-web" 8088/tcp)
for _ in $(seq 30); do
  if grep -q ready <<< "$(docker logs "$name-backend" 2>&1)" && curl -s -o /dev/null "http://$address/"; then break; fi
  sleep 1
done
request() {
  curl -s -o /dev/null -m 10 -H 'X-Telegram-Init-Data: probe-init-data' -H 'X-DL-CSRF: probe-csrf' \
    -H 'Cookie: DL_SESSION=probe-cookie' "http://$address/api/v1/checkins/$token?x=probe-query" || true
}
request
docker rm --force "$name-backend" > /dev/null
request
sleep 1
log=$(docker logs "$name-web" 2>&1)
# Both failures must have left a line, otherwise the test proves nothing.
grep -q 'aborting with incomplete response' <<< "$log" || { echo "FAIL: no line about the answer that broke off"; exit 1; }
grep -q 'http.log.error' <<< "$log" || { echo "FAIL: no line about the backend that does not answer"; exit 1; }
if found=$(grep -oE 'probe-[a-z]+(-[a-z]+)?' <<< "$log" | sort -u) && [[ $found ]]; then
  echo "FAIL: the log of the web server holds: ${found//$'\n'/ }"
  exit 1
fi
echo "OK: the web server logs a failed request without its headers, cookies and tokens"
