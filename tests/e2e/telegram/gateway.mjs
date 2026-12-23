// The only container with published ports. It ends TLS for the web server, as a tunnel does, and forwards the
// ports of Mailpit and of the control API.
import net from "node:net";
import tls from "node:tls";
import { createWriteStream, mkdirSync, readFileSync } from "node:fs";

/** Every byte between the browsers and the web server, inside TLS: one file per connection and direction. */
const TRAFFIC = "/tmp/traffic";
mkdirSync(TRAFFIC, { recursive: true });
let connections = 0;
function record(from, to) {
  const name = `${TRAFFIC}/${String(++connections).padStart(5, "0")}`;
  from.pipe(createWriteStream(`${name}-request`));
  to.pipe(createWriteStream(`${name}-answer`));
}

const forward = (host, port, watch = () => {}) => (socket) => {
  const target = net.connect(port, host);
  watch(socket, target);
  socket.pipe(target);
  target.pipe(socket);
  for (const [one, other] of [[socket, target], [target, socket]]) {
    one.on("error", () => other.destroy());
    one.on("close", () => other.destroy());
  }
};

const certificate = {
  key: readFileSync("/e2e/certs/web.key"),
  cert: readFileSync("/e2e/certs/web.pem"),
  ALPNProtocols: ["http/1.1"],
};
tls.createServer(certificate, forward("web", 8088, record)).on("tlsClientError", () => {}).listen(18188);
net.createServer(forward("mailpit", 8025)).listen(18125);
net.createServer(forward("telegram", 8090)).listen(18190);
