package kz.dlp.notifications;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.context.ApplicationContext;

/** Texts for {@code delivery.payload} that {@link Outbox} itself never writes. */
public final class StoredTexts {

    private StoredTexts() {
    }

    /** Any text under the key of this application, for this delivery. */
    public static byte[] encrypted(ApplicationContext context, UUID deliveryId, String text) {
        return context.getBean(PayloadCipher.class).encrypt(deliveryId, text.getBytes(StandardCharsets.UTF_8));
    }
}
