package kz.dlp.shared.crypto;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A trusted person's confirmation as it is signed (FR-CRY-16), format v2 of the crypto core. The values are taken
 * exactly as the Mini App sent them; {@code issuedAt} is the string sent, not a parsed time.
 */
public record Confirmation(String ownerId, String trustedPersonId, String activationId, String issuedAt,
        List<Item> items) {

    private static final byte[] DOMAIN = "dl/v2/confirmation".getBytes(StandardCharsets.UTF_8);
    private static final long MAX_U32 = 0xFFFF_FFFFL;

    public Confirmation {
        items = List.copyOf(items);
    }

    /** One share re-sealed for one recipient of one capsule. */
    public record Item(String capsuleId, long keyVersion, String recipientId, byte[] sealedShare) {
    }

    /**
     * The canonical bytes that are signed:
     * {@code "dl/v2/confirmation" 0x00 | str(ownerId) | str(trustedPersonId) | str(activationId) | str(issuedAt) |
     * u32(item count) | per item: str(capsuleId) u32(keyVersion) str(recipientId) bytes(sealedShare)}, where
     * str and bytes are a u32 big-endian length and the data, strings in UTF-8.
     *
     * @throws IllegalArgumentException for the same input the crypto core refuses: no items, a repeated capsule
     *     and recipient, a key version outside 1..2^32-1, an empty field or an empty share
     */
    public byte[] canonicalBytes() {
        if (items.isEmpty()) {
            throw new IllegalArgumentException("A confirmation must carry at least one re-sealed share");
        }
        var out = new ByteArrayOutputStream();
        out.writeBytes(DOMAIN);
        out.write(0);
        text(out, ownerId);
        text(out, trustedPersonId);
        text(out, activationId);
        text(out, issuedAt);
        u32(out, items.size());
        Set<List<String>> seen = new HashSet<>();
        for (Item item : items) {
            if (!seen.add(List.of(item.capsuleId(), item.recipientId()))) {
                throw new IllegalArgumentException("Duplicate capsule and recipient in confirmation");
            }
            if (item.keyVersion() < 1) {
                throw new IllegalArgumentException("Key version must be at least 1");
            }
            if (item.sealedShare().length == 0) {
                throw new IllegalArgumentException("Empty sealed share");
            }
            text(out, item.capsuleId());
            u32(out, item.keyVersion());
            text(out, item.recipientId());
            field(out, item.sealedShare());
        }
        return out.toByteArray();
    }

    private static void text(ByteArrayOutputStream out, String value) {
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Empty field in confirmation");
        }
        field(out, value.getBytes(StandardCharsets.UTF_8));
    }

    private static void field(ByteArrayOutputStream out, byte[] value) {
        u32(out, value.length);
        out.writeBytes(value);
    }

    private static void u32(ByteArrayOutputStream out, long value) {
        if (value < 0 || value > MAX_U32) {
            throw new IllegalArgumentException("Value out of uint32 range");
        }
        out.write((int) (value >>> 24));
        out.write((int) (value >>> 16));
        out.write((int) (value >>> 8));
        out.write((int) value);
    }
}
