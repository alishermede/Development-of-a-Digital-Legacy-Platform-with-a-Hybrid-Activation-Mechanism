package kz.dlp.shared.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.net.InetAddress;
import org.apache.coyote.AbstractProtocol;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DevConnectorTests {

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "0.0.0.0"})
    void listensOnLoopbackOrInsideAContainer(String address) throws Exception {
        DevConnector dev = new DevConnector(0, address);

        assertThat(((AbstractProtocol<?>) dev.connector().getProtocolHandler()).getAddress())
                .isEqualTo(InetAddress.getByName(address));
    }

    @ParameterizedTest
    @ValueSource(strings = {"192.168.1.10", "localhost", "::", "::1", ""})
    void refusesAnyOtherAddress(String address) {
        assertThatIllegalStateException().isThrownBy(() -> new DevConnector(0, address))
                .withMessageContaining("dl.demo.dev-address");
    }
}
