package kz.dlp.shared.demo;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.AbstractProtocol;

/**
 * A second Tomcat connector that serves only {@code /api/v1/dev/**}. It listens on 127.0.0.1, so it cannot be
 * reached from another machine; the public tunnel points at the main port, where {@code /dev} is denied.
 */
final class DevConnector {

    private final Connector connector = new Connector();

    DevConnector(int port) {
        connector.setPort(port);
        ((AbstractProtocol<?>) connector.getProtocolHandler()).setAddress(loopback());
    }

    Connector connector() {
        return connector;
    }

    /** Whether the request arrived through this connector. */
    boolean receives(HttpServletRequest request) {
        return request.getLocalPort() == connector.getLocalPort();
    }

    private static InetAddress loopback() {
        try {
            return InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
