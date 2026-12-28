package kz.dlp;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import kz.dlp.shared.crypto.Confirmation;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Trusted persons and recipients with a Telegram account and a real Ed25519 key, their Mini App requests and their
 * signed confirmations, and the owner's upload of a content. For the tests of the release and the evaluation scenarios.
 */
public final class TestPersons {

    private static final String INIT_DATA_HEADER = "X-Telegram-Init-Data";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SecureRandom RANDOM = new SecureRandom();

    private TestPersons() {
    }

    /** A person with a Telegram account and a real key. */
    public record Holder(UUID personId, long telegramUserId, Ed25519PrivateKeyParameters key) {

        public byte[] publicKey() {
            return key.generatePublicKey().getEncoded();
        }
    }

    /** What the Mini App does with one share of the task: opens it and seals it to this recipient. */
    @FunctionalInterface
    public interface Reseal {
        byte[] apply(byte[] sealedShare, byte[] recipientKey);
    }

    /** Invites a person, accepts past the bot with a new key, and the owner marks the key as compared. */
    public static Holder verified(OwnerClient owner, JdbcClient jdbc, String role) {
        Holder holder = accepted(owner, jdbc, role);
        owner.expect(204, "POST", "/api/v1/persons/" + holder.personId() + "/verify-key",
                "{\"publicKey\":\"" + b64(holder.publicKey()) + "\"}");
        return holder;
    }

    /** Invites a person, who accepts past the bot with a new key that the owner has not compared yet. */
    public static Holder accepted(OwnerClient owner, JdbcClient jdbc, String role) {
        UUID personId = UUID.fromString(owner.expect(201, "POST", "/api/v1/persons", "{\"roles\":[\"" + role
                + "\"],\"name\":\"Айгерим\",\"phone\":\"+7703" + ThreadLocalRandom.current().nextInt(1_000_000,
                10_000_000) + "\"}").path("personId").asString());
        Holder holder = new Holder(personId, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                new Ed25519PrivateKeyParameters(RANDOM));
        UUID contactId = UUID.randomUUID();
        jdbc.sql("insert into contact (id, telegram_user_id, public_key, language, created_at) values (?, ?, ?, 'ru', now())")
                .params(contactId, holder.telegramUserId(), holder.publicKey()).update();
        jdbc.sql("update person set contact_id = ?, invitation = 'ACCEPTED', invitation_token_hash = null where id = ?")
                .params(contactId, personId).update();
        return holder;
    }

    /** A request of this person's Mini App with fresh initData; the response is checked against the contract. */
    public static JsonNode mini(int port, Holder holder, Instant now, String method, String path,
            @Nullable String json, int status, @Nullable String code) {
        HttpResponse<String> response = TestHttp.send(method, "http://127.0.0.1:" + port + path, json,
                INIT_DATA_HEADER, TestInitData.of(holder.telegramUserId(), now));
        String contractPath = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
        TestHttp.assertMatchesContract(Request.Method.valueOf(method), contractPath, response);
        if (code != null) {
            return TestHttp.problem(response, status, code);
        }
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return response.body().isEmpty() ? JSON.createObjectNode() : TestHttp.json(response);
    }

    /** The answer to this person's Mini App when it downloads the content of a capsule. */
    public static HttpResponse<byte[]> download(int port, Holder holder, Instant now, UUID capsule) {
        return bytes(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/mini/capsules/" + capsule
                + "/content")).header(INIT_DATA_HEADER, TestInitData.of(holder.telegramUserId(), now)).GET().build());
    }

    /** The owner's upload of an encrypted content for this key version; the upload ID. */
    public static String upload(int port, OwnerClient owner, UUID capsule, int keyVersion, byte[] content) {
        HttpResponse<byte[]> response = bytes(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                        + "/api/v1/capsules/" + capsule + "/content"))
                .headers(owner.owner().headers("Content-Type", "application/octet-stream", "X-DL-Key-Version",
                        Integer.toString(keyVersion)))
                .PUT(HttpRequest.BodyPublishers.ofByteArray(content)).build());
        assertThat(response.statusCode()).as(new String(response.body())).isEqualTo(201);
        return JSON.readTree(response.body()).path("uploadId").asString();
    }

    /** One item for every capsule and recipient of the task ({@code GET /mini/confirmations/{ownerId}}). */
    public static List<Confirmation.Item> items(JsonNode task, Reseal reseal) {
        List<Confirmation.Item> items = new ArrayList<>();
        for (JsonNode capsule : task.path("capsules")) {
            byte[] share = Base64.getDecoder().decode(capsule.path("sealedShare").asString());
            for (JsonNode recipient : capsule.path("recipients")) {
                items.add(new Confirmation.Item(capsule.path("capsuleId").asString(),
                        capsule.path("keyVersion").asInt(), recipient.path("recipientId").asString(),
                        reseal.apply(share, Base64.getDecoder().decode(recipient.path("publicKey").asString()))));
            }
        }
        return items;
    }

    /** The body of a confirmation, signed with {@code key} in the format {@code dl/v2/confirmation}. */
    public static String confirmation(UUID ownerId, UUID personId, String activationId, String issuedAt,
            List<Confirmation.Item> items, Ed25519PrivateKeyParameters key) {
        StringBuilder json = new StringBuilder();
        for (Confirmation.Item item : items) {
            json.append(json.isEmpty() ? "" : ",").append("{\"capsuleId\":\"").append(item.capsuleId())
                    .append("\",\"keyVersion\":").append(item.keyVersion()).append(",\"recipientId\":\"")
                    .append(item.recipientId()).append("\",\"sealedShare\":\"").append(b64(item.sealedShare()))
                    .append("\"}");
        }
        byte[] signature = sign(key, new Confirmation(ownerId.toString(), personId.toString(), activationId, issuedAt,
                items));
        return "{\"activationId\":\"" + activationId + "\",\"issuedAt\":\"" + issuedAt + "\",\"items\":[" + json
                + "],\"signature\":\"" + b64(signature) + "\"}";
    }

    public static byte[] sign(Ed25519PrivateKeyParameters key, Confirmation confirmation) {
        byte[] message = confirmation.canonicalBytes();
        Ed25519Signer signer = new Ed25519Signer();
        signer.init(true, key);
        signer.update(message, 0, message.length);
        return signer.generateSignature();
    }

    private static HttpResponse<byte[]> bytes(HttpRequest request) {
        try {
            return HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
