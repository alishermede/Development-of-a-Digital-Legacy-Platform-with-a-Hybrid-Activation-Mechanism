package kz.dlp.shared.demo;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.AbstractProtocol;

/**
 * A second Tomcat connector that serves only {@code /api/v1/dev/**}. It is reachable only from this machine; the
 * public tunnel reaches only the main port, through the web server of the stand, where {@code /dev} is denied.
 *
 * <p>It listens on 127.0.0.1. In Docker the address is 0.0.0.0, because a port bound to the loopback of a container
 * cannot be published; {@code compose.demo.yaml} publishes it only on 127.0.0.1 of the host. Any other address is
 * refused, so a wrong setting cannot open the connector to the network.
 */
final class DevConnector {

    private final Connector connector = new Connector();

    DevConnector(int port, String address) {
        connector.setPort(port);
        ((AbstractProtocol<?>) connector.getProtocolHandler()).setAddress(parse(address));
    }

    Connector connector() {
        return connector;
    }

    /** Whether the request arrived through this connector. */
    boolean receives(HttpServletRequest request) {
        return request.getLocalPort() == connector.getLocalPort();
    }

    private static InetAddress parse(String address) {
        byte[] bytes = switch (address.strip()) {
            case "127.0.0.1" -> new byte[] {127, 0, 0, 1};
            case "0.0.0.0" -> new byte[4];
            default -> throw new IllegalStateException(
                    "dl.demo.dev-address must be 127.0.0.1, or 0.0.0.0 inside a container");
        };
        try {
            return InetAddress.getByAddress(bytes);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
