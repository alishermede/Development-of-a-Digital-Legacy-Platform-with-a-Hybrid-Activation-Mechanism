package kz.dlp.capsules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.atlassian.oai.validator.model.Request.Method;
import java.io.IOException;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.TestHttp;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.error.ProblemCodes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Capsules, their encrypted content and the commit of shares over real HTTP, against the contract (DIP-39). The
 * server treats titles, wrapped keys, content and shares as opaque bytes, so random bytes stand in for them.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class})
class CapsulesTests {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final int MAX = 50_000_029;

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RequestMappingHandlerAdapter handlerAdapter;

    @Autowired
    Capsules capsules;

    OwnerClient owner;
    int nextPhone;

    @BeforeEach
    void newOwner() {
        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now()));
        nextPhone = 0;
    }

    // Create, read, change and delete

    @Test
    void anUploadDuringACheckInIsRefusedBeforeItsBodyIsRead() {
        UUID recipient = person("RECIPIENT");
        UUID id = UUID.randomUUID();
        owner.expect(201, "POST", "/api/v1/capsules", create(id, TestOwners.bytes(45), List.of(recipient)));
        jdbc.sql("""
                insert into activation_process (owner_id, state, stage, activation_id, updated_at)
                values (?, 'CHECK_IN_PENDING', 'SCHEDULED', ?, now())""")
                .params(owner.owner().id(), UUID.randomUUID()).update();
        boolean[] read = {false};
        InputStream body = new InputStream() {
            @Override
            public int read() {
                read[0] = true;
                return -1;
            }
        };
        assertThatThrownBy(() -> capsules.upload(owner.owner().id(), id, 1, 1000, body))
                .isInstanceOfSatisfying(ApiException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ProblemCodes.ACTIVATION_IN_PROGRESS));
        assertThat(read[0]).as("the body is never read (review of #54)").isFalse();
    }

    @Test
    void aNewCapsuleHasNoContentAndNoShares() {
        UUID recipient = person("RECIPIENT");
        UUID id = UUID.randomUUID();
        byte[] title = TestOwners.bytes(45);
        JsonNode created = owner.expect(201, "POST", "/api/v1/capsules", create(id, title, List.of(recipient)));
        assertThat(created.path("id").asString()).isEqualTo(id.toString());
        assertThat(created.path("keyVersion").asInt()).isZero();
        assertThat(created.path("encryptedTitle").asString()).isEqualTo(b64(title));
        assertThat(created.path("recipientIds").toString()).isEqualTo("[\"" + recipient + "\"]");
        assertThat(created.path("releaseDelayDays").asInt()).isZero();
        assertThat(created.path("sharesReady").asBoolean()).isFalse();
        assertThat(created.path("uploadPending").asBoolean()).isFalse();
        assertThat(created.has("sizeBytes")).isFalse();
        assertThat(owner.expect(200, "GET", "/api/v1/capsules", null)).hasSize(1);
        assertThat(owner.expect(200, "GET", "/api/v1/capsules/" + id, null).path("id").asString())
                .isEqualTo(id.toString());
        // The cabinet downloads with Accept: application/octet-stream.
        TestHttp.problem(owner.send("GET", "/api/v1/capsules/" + id + "/content", null,
                "Accept", "application/octet-stream"), 404, ProblemCodes.NOT_FOUND);
        owner.problem(409, "CAPSULE_EXISTS", "POST", "/api/v1/capsules", create(id, title, List.of(recipient)));
    }

    @Test
    void recipientsMustBeTheOwnersRecipients() {
        UUID trusted = person("TRUSTED_PERSON");
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/capsules",
                create(UUID.randomUUID(), TestOwners.bytes(45), List.of(trusted)));
        OwnerClient other = new OwnerClient(port, TestOwners.create(jdbc, clock.now()));
        UUID foreign = UUID.fromString(other.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"RECIPIENT\"],\"name\":\"X\",\"phone\":\"+77010000000\"}").path("personId").asString());
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/capsules",
                create(UUID.randomUUID(), TestOwners.bytes(45), List.of(foreign)));
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/capsules",
                create(UUID.randomUUID(), TestOwners.bytes(45), List.of()));
        assertThat(owner.expect(200, "GET", "/api/v1/capsules", null)).isEmpty();
    }

    @Test
    void aPersonWhoDeclinedCannotBecomeARecipientButCanBeRemoved() {
        UUID declined = person("RECIPIENT");
        UUID other = person("RECIPIENT");
        UUID third = person("RECIPIENT");
        UUID id = UUID.randomUUID();
        owner.expect(201, "POST", "/api/v1/capsules", create(id, TestOwners.bytes(45), List.of(declined)));
        TestOwners.decline(jdbc, declined);

        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/capsules",
                create(UUID.randomUUID(), TestOwners.bytes(45), List.of(other, declined)));
        UUID second = capsule(other);
        owner.problem(422, ProblemCodes.INVALID, "PATCH", "/api/v1/capsules/" + second, recipients(other, declined));

        // The capsule that already has this recipient: other changes, adding someone, removing the person, deleting.
        owner.expect(200, "PATCH", "/api/v1/capsules/" + id, "{\"releaseDelayDays\":3}");
        owner.expect(200, "PATCH", "/api/v1/capsules/" + id, recipients(declined, other));
        assertThat(owner.expect(200, "PATCH", "/api/v1/capsules/" + id, recipients(other, third)).path("recipientIds"))
                .hasSize(2);
        owner.problem(422, ProblemCodes.INVALID, "PATCH", "/api/v1/capsules/" + id, recipients(other, declined));
        owner.expect(204, "DELETE", "/api/v1/persons/" + declined, null);

        UUID deleted = capsule(third);
        TestOwners.decline(jdbc, third);
        owner.expect(204, "DELETE", "/api/v1/capsules/" + deleted, null);
    }

    @Test
    void twentyCapsulesAtMost() {
        UUID recipient = person("RECIPIENT");
        for (int i = 0; i < 20; i++) {
            owner.expect(201, "POST", "/api/v1/capsules", create(UUID.randomUUID(), TestOwners.bytes(45),
                    List.of(recipient)));
        }
        owner.problem(409, "LIMIT_REACHED", "POST", "/api/v1/capsules",
                create(UUID.randomUUID(), TestOwners.bytes(45), List.of(recipient)));
    }

    @Test
    void repeatedOrTooManyRecipientsAreRefused() {
        UUID recipient = person("RECIPIENT");
        // The same ID twice, also in another letter case, is refused and never merged.
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/capsules",
                create(UUID.randomUUID(), TestOwners.bytes(45), List.of(recipient, recipient)));
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/capsules", create(UUID.randomUUID(),
                TestOwners.bytes(45), List.of(recipient)).replace("\"]}", "\",\"" + recipient.toString()
                .toUpperCase() + "\"]}"));
        List<UUID> many = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            many.add(UUID.randomUUID());
        }
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/capsules",
                create(UUID.randomUUID(), TestOwners.bytes(45), many));
        UUID id = capsule(recipient);
        owner.problem(422, ProblemCodes.INVALID, "PATCH", "/api/v1/capsules/" + id,
                "{\"recipientIds\":[\"" + recipient + "\",\"" + recipient + "\"]}");
        owner.problem(422, ProblemCodes.INVALID, "PATCH", "/api/v1/capsules/" + id,
                "{\"recipientIds\":[\"" + recipient + "\",null]}");
        assertThat(owner.expect(200, "GET", "/api/v1/capsules", null)).hasSize(1);
    }

    @Test
    void anUploadNeedsOctetStreamAndAValidKeyVersionHeader() {
        UUID id = capsule(person("RECIPIENT"));
        String path = "/api/v1/capsules/" + id + "/content";
        byte[] content = TestOwners.bytes(100);
        // Without a Content-Type Spring would take the body for application/octet-stream.
        TestHttp.problem(rawUpload(path, content, "X-DL-Key-Version", "1"), 415, ProblemCodes.UNSUPPORTED_MEDIA_TYPE);
        TestHttp.problem(rawUpload(path, content, "Content-Type", "text/plain", "X-DL-Key-Version", "1"), 415,
                ProblemCodes.UNSUPPORTED_MEDIA_TYPE);
        for (String version : List.of("0", "-1", "one", "1.5", "")) {
            JsonNode problem = TestHttp.problem(version.isEmpty()
                    ? rawUpload(path, content, "Content-Type", "application/octet-stream")
                    : rawUpload(path, content, "Content-Type", "application/octet-stream", "X-DL-Key-Version",
                            version), 422, ProblemCodes.INVALID);
            // The problem names the header, never the Java parameter behind it.
            assertThat(problem.path("detail").asString()).as(version)
                    .isEqualTo("Invalid value: X-DL-Key-Version.");
        }
        assertThat(owner.expect(200, "GET", "/api/v1/capsules/" + id, null).path("uploadPending").asBoolean())
                .isFalse();
    }

    @Test
    void anotherOwnersCapsuleIsNotFound() {
        UUID id = capsule(person("RECIPIENT"));
        OwnerClient other = new OwnerClient(port, TestOwners.create(jdbc, clock.now()));
        String path = "/api/v1/capsules/" + id;
        other.problem(404, ProblemCodes.NOT_FOUND, "GET", path, null);
        other.problem(404, ProblemCodes.NOT_FOUND, "PATCH", path, "{\"releaseDelayDays\":3}");
        other.problem(404, ProblemCodes.NOT_FOUND, "DELETE", path, null);
        TestHttp.problem(other.send("GET", path + "/content", null, "Accept", "application/octet-stream"), 404,
                ProblemCodes.NOT_FOUND);
        TestHttp.problem(upload(other, id, 1, BodyPublishers.ofByteArray(TestOwners.bytes(100))), 404,
                ProblemCodes.NOT_FOUND);
        assertThat(other.expect(200, "GET", "/api/v1/capsules", null)).isEmpty();
    }

    @Test
    void recipientsAndDelayChangeAndAListedRecipientStays() {
        UUID first = person("RECIPIENT");
        UUID second = person("RECIPIENT");
        UUID id = capsule(first);
        JsonNode changed = owner.expect(200, "PATCH", "/api/v1/capsules/" + id,
                "{\"recipientIds\":[\"" + second + "\"],\"releaseDelayDays\":30}");
        assertThat(changed.path("recipientIds").toString()).isEqualTo("[\"" + second + "\"]");
        assertThat(changed.path("releaseDelayDays").asInt()).isEqualTo(30);
        owner.problem(409, "RECIPIENT_IN_USE", "DELETE", "/api/v1/persons/" + second, null);
        owner.problem(409, "RECIPIENT_IN_USE", "PATCH", "/api/v1/persons/" + second,
                "{\"roles\":[\"TRUSTED_PERSON\"]}");
        owner.expect(204, "DELETE", "/api/v1/persons/" + first, null);
    }

    // Content and shares

    @Test
    void contentAndSharesOfVersionOneAreCommittedTogether() {
        Setup setup = readyOwner(2, 2);
        UUID id = capsule(setup.recipient());
        byte[] content = TestOwners.bytes(3 * DatabaseFileStorage.SLICE_BYTES + 123);
        JsonNode pending = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(content))));
        assertThat(pending.path("keyVersion").asInt()).isEqualTo(1);
        assertThat(pending.path("sizeBytes").asInt()).isEqualTo(content.length);
        assertThat(owner.expect(200, "GET", "/api/v1/capsules/" + id, null).path("uploadPending").asBoolean())
                .isTrue();

        byte[] title = TestOwners.bytes(50);
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, pending.path("uploadId").asString(), 2, title, setup.trusted()));
        JsonNode committed = owner.expect(200, "GET", "/api/v1/capsules/" + id, null);
        assertThat(committed.path("keyVersion").asInt()).isEqualTo(1);
        assertThat(committed.path("sizeBytes").asInt()).isEqualTo(content.length);
        assertThat(committed.path("encryptedTitle").asString()).isEqualTo(b64(title));
        assertThat(committed.path("uploadPending").asBoolean()).isFalse();
        assertThat(committed.path("sharesReady").asBoolean()).isTrue();

        HttpResponse<byte[]> download = download(id);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.headers().firstValue("X-DL-Key-Version")).hasValue("1");
        assertThat(download.headers().firstValue("Content-Length")).hasValue(Integer.toString(content.length));
        assertThat(download.body()).isEqualTo(content);

        owner.problem(409, "STALE_VERSION", "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, pending.path("uploadId").asString(), 2, title, setup.trusted()));
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares", shares(1, null, 2, title, setup.trusted()));
        assertThat(jdbc.sql("select count(*) from sealed_share where capsule_id = ?").param(id).query(Integer.class)
                .single()).isEqualTo(2);
    }

    @Test
    void aNewUploadReplacesThePendingOne() {
        Setup setup = readyOwner(1, 1);
        UUID id = capsule(setup.recipient());
        String first = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        byte[] content = TestOwners.bytes(200);
        String second = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(content))))
                .path("uploadId").asString();
        owner.problem(409, "STALE_UPLOAD", "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, first, 1, TestOwners.bytes(50), setup.trusted()));
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, second, 1, TestOwners.bytes(50), setup.trusted()));
        assertThat(download(id).body()).isEqualTo(content);

        byte[] next = TestOwners.bytes(300);
        TestHttp.problem(upload(owner, id, 1, BodyPublishers.ofByteArray(next)), 409, "STALE_VERSION");
        TestHttp.problem(upload(owner, id, 3, BodyPublishers.ofByteArray(next)), 409, "STALE_VERSION");
        String version2 = TestHttp.json(expect(201, upload(owner, id, 2, BodyPublishers.ofByteArray(next))))
                .path("uploadId").asString();
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(2, version2, 1, TestOwners.bytes(50), setup.trusted()));
        assertThat(download(id).body()).isEqualTo(next);
        assertThat(jdbc.sql("select count(*) from capsule_content where capsule_id = ?").param(id)
                .query(Integer.class).single()).as("the old version is deleted").isEqualTo(1);
    }

    @Test
    void aPendingUploadExpiresAfterTwentyFourHours() {
        Setup setup = readyOwner(1, 1);
        UUID id = capsule(setup.recipient());
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        clock.tick(Duration.ofHours(24));
        owner = new OwnerClient(port, TestOwners.login(jdbc, owner.owner().id(), clock.now()));
        assertThat(owner.expect(200, "GET", "/api/v1/capsules/" + id, null).path("uploadPending").asBoolean())
                .isFalse();
        owner.problem(409, "STALE_UPLOAD", "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, uploadId, 1, TestOwners.bytes(50), setup.trusted()));
    }

    @Test
    void contentUpToTheLimitIsStreamedBothWays() throws Exception {
        Setup setup = readyOwner(1, 1);
        UUID id = capsule(setup.recipient());
        // Without Content-Length (chunked), so the server counts the bytes itself.
        BodyPublisher chunked = BodyPublishers.ofInputStream(() -> new Pattern(MAX));
        long before = serverAllocatedBytes();
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, chunked))).path("uploadId").asString();
        assertThat(serverAllocatedBytes() - before).as("bytes allocated by the server threads during the upload")
                .isLessThan(16L * 1024 * 1024);
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, uploadId, 1, TestOwners.bytes(50), setup.trusted()));

        HttpResponse<InputStream> download = CLIENT.send(HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/api/v1/capsules/" + id + "/content"))
                .headers(owner.owner().headers()).GET().build(), BodyHandlers.ofInputStream());
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(sha256(download.body())).isEqualTo(sha256(new Pattern(MAX)));

        TestHttp.problem(upload(owner, id, 2, BodyPublishers.ofInputStream(() -> new Pattern(MAX + 1))), 413,
                ProblemCodes.TOO_LARGE);
        assertThat(owner.expect(200, "GET", "/api/v1/capsules/" + id, null).path("uploadPending").asBoolean())
                .isFalse();
    }

    @Test
    void aDeclaredLengthAboveTheLimitIsRefusedBeforeTheBody() throws IOException {
        UUID id = capsule(person("RECIPIENT"));
        // A raw request that announces one byte too many and sends only the first kilobyte: the answer must not
        // wait for the rest. (Spring reads the first byte to tell an empty body from a missing one.)
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            TestOwners.Owner session = owner.owner();
            String request = "PUT /api/v1/capsules/" + id + "/content HTTP/1.1\r\n"
                    + "Host: 127.0.0.1:" + port + "\r\n"
                    + "Cookie: DL_SESSION=" + session.session() + "; DL_CSRF=" + session.csrf() + "\r\n"
                    + "X-DL-CSRF: " + session.csrf() + "\r\n"
                    + "X-DL-Key-Version: 1\r\n"
                    + "Content-Type: application/octet-stream\r\n"
                    + "Content-Length: " + (MAX + 1) + "\r\n"
                    + "Connection: close\r\n\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().write(TestOwners.bytes(1024));
            socket.getOutputStream().flush();
            BufferedReader answer = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                    StandardCharsets.UTF_8));
            assertThat(answer.readLine()).isEqualTo("HTTP/1.1 413 ");
        }
        TestHttp.problem(upload(owner, id, 1, BodyPublishers.ofByteArray(TestOwners.bytes(28))), 422,
                ProblemCodes.INVALID);
    }

    @Test
    void uploadBodiesAreNotReadIntoMemory() {
        List<HttpMessageConverter<?>> readers = handlerAdapter.getMessageConverters().stream()
                .filter(converter -> converter.canRead(Resource.class, MediaType.APPLICATION_OCTET_STREAM)).toList();
        assertThat(readers.getFirst()).isInstanceOf(StreamingUploads.StreamingResourceReader.class);
    }

    @Test
    void sharesGoExactlyToTheTrustedPersonsWithVerifiedKeys() {
        Setup setup = readyOwner(3, 2);
        UUID id = capsule(setup.recipient());
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        String path = "/api/v1/capsules/" + id + "/shares";
        byte[] title = TestOwners.bytes(50);
        List<UUID> two = setup.trusted().subList(0, 2);
        owner.problem(409, "SHARES_MISMATCH", "PUT", path, shares(1, uploadId, 2, title, two));
        owner.problem(409, "SHARES_MISMATCH", "PUT", path, shares(1, uploadId, 3, title, setup.trusted()));
        List<UUID> withRecipient = new ArrayList<>(setup.trusted());
        withRecipient.set(2, setup.recipient());
        owner.problem(409, "SHARES_MISMATCH", "PUT", path, shares(1, uploadId, 2, title, withRecipient));

        UUID unverified = person("TRUSTED_PERSON");
        TestOwners.accept(jdbc, unverified, TestOwners.bytes(32), clock.now());
        List<UUID> withUnverified = new ArrayList<>(two);
        withUnverified.add(unverified);
        owner.problem(409, "KEY_NOT_VERIFIED", "PUT", path, shares(1, uploadId, 2, title, withUnverified));

        owner.problem(422, ProblemCodes.INVALID, "PUT", path, shares(1, uploadId, 4, title, setup.trusted()));
        owner.problem(422, ProblemCodes.INVALID, "PUT", path, shares(1, null, 2, title, setup.trusted()));
        owner.problem(422, ProblemCodes.INVALID, "PUT", path,
                shares(1, uploadId, 2, title, setup.trusted()).replace("\"scheme\":\"shamir\"", "\"scheme\":\"copy\""));
        owner.problem(422, ProblemCodes.INVALID, "PUT", path,
                shares(1, uploadId, 2, title, setup.trusted()).replace("\"n\":3", "\"n\":2"));
        // No null among the shares, alone or after valid ones.
        String valid = shares(1, uploadId, 2, title, setup.trusted());
        String withNull = valid.replace("}]", "},null]");
        String onlyNull = valid.replaceFirst("\"shares\":\\[.*]", "\"shares\":[null]");
        assertThat(withNull).isNotEqualTo(valid);
        assertThat(onlyNull).isNotEqualTo(valid);
        owner.problem(422, ProblemCodes.INVALID, "PUT", path, withNull);
        owner.problem(422, ProblemCodes.INVALID, "PUT", path, onlyNull);
        owner.expect(204, "PUT", path, valid);
    }

    @Test
    void sharesNameExactlyTheRecipientsWithVerifiedKeys() {
        Setup setup = readyOwner(1, 1);
        UUID id = capsule(setup.recipient());
        byte[] key = TestOwners.bytes(32);
        TestOwners.accept(jdbc, setup.recipient(), key, clock.now());
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        String path = "/api/v1/capsules/" + id + "/shares";
        byte[] title = TestOwners.bytes(50);
        String named = TestOwners.recipientKey(setup.recipient(), key);
        owner.problem(409, "SHARES_MISMATCH", "PUT", path, shares(1, uploadId, 1, title, setup.trusted(), named));

        verify(setup.recipient(), key);
        owner.problem(409, "SHARES_MISMATCH", "PUT", path, shares(1, uploadId, 1, title, setup.trusted()));
        owner.problem(409, "SHARES_MISMATCH", "PUT", path, shares(1, uploadId, 1, title, setup.trusted(),
                TestOwners.recipientKey(setup.recipient(), TestOwners.bytes(32))));
        UUID other = person("RECIPIENT");
        byte[] otherKey = TestOwners.bytes(32);
        TestOwners.accept(jdbc, other, otherKey, clock.now());
        verify(other, otherKey);
        owner.problem(409, "SHARES_MISMATCH", "PUT", path, shares(1, uploadId, 1, title, setup.trusted(),
                named + "," + TestOwners.recipientKey(other, otherKey)));
        owner.problem(422, ProblemCodes.INVALID, "PUT", path,
                shares(1, uploadId, 1, title, setup.trusted(), named + "," + named));
        owner.expect(204, "PUT", path, shares(1, uploadId, 1, title, setup.trusted(), named));
        assertThat(ready(id)).isTrue();
    }

    @Test
    void sharesAreOutOfDateWhenARecipientOrTheirVerifiedKeyChanges() {
        Setup setup = readyOwner(1, 1);
        UUID id = capsule(setup.recipient());
        firstCommit(id, 1, setup.trusted());
        assertThat(ready(id)).as("nobody can be named yet").isTrue();
        String path = "/api/v1/capsules/" + id;
        byte[] title = TestOwners.bytes(50);

        byte[] key = TestOwners.bytes(32);
        TestOwners.accept(jdbc, setup.recipient(), key, clock.now());
        assertThat(ready(id)).as("accepted, not compared").isTrue();
        verify(setup.recipient(), key);
        assertThat(ready(id)).as("a recipient whom the shares do not name").isFalse();
        owner.expect(204, "PUT", path + "/shares", shares(1, null, 1, title, setup.trusted(),
                TestOwners.recipientKey(setup.recipient(), key)));
        assertThat(ready(id)).isTrue();

        byte[] newKey = TestOwners.bytes(32);
        TestOwners.changeKey(jdbc, setup.recipient(), newKey);
        verify(setup.recipient(), newKey);
        assertThat(ready(id)).as("named with an earlier key").isFalse();
        owner.expect(204, "PUT", path + "/shares", shares(1, null, 1, title, setup.trusted(),
                TestOwners.recipientKey(setup.recipient(), newKey)));
        assertThat(ready(id)).isTrue();

        owner.expect(200, "PATCH", path, "{\"recipientIds\":[\"" + person("RECIPIENT") + "\"]}");
        assertThat(ready(id)).as("names somebody who is no recipient any more").isFalse();
    }

    @Test
    void concurrentCommitsNeverMixTwoShareSets() {
        Setup setup = readyOwner(3, 2);
        UUID id = capsule(setup.recipient());
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        String path = "/api/v1/capsules/" + id + "/shares";
        byte[] title = TestOwners.bytes(50);
        List<Integer> commits = parallel(path, shares(1, uploadId, 2, title, setup.trusted()),
                shares(1, uploadId, 2, title, setup.trusted()));
        assertThat(commits).as("the same upload is committed once").containsExactlyInAnyOrder(204, 409);

        List<String> resplits = List.of(shares(1, null, 2, title, setup.trusted()),
                shares(1, null, 2, title, setup.trusted()));
        assertThat(parallel(path, resplits.get(0), resplits.get(1))).containsExactly(204, 204);
        List<String> stored = jdbc.sql("select sealed_share from sealed_share where capsule_id = ? order by person_id::text")
                .param(id).query((rs, row) -> b64(rs.getBytes(1))).list();
        assertThat(resplits.stream().map(CapsulesTests::sealedShares).toList())
                .as("the stored set is one of the two, never a mix").contains(stored);
        assertThat(ready(id)).isTrue();
    }

    @Test
    void readinessFollowsKKeysAndRoles() {
        Setup setup = readyOwner(2, 2);
        UUID id = capsule(setup.recipient());
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        byte[] title = TestOwners.bytes(50);
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares", shares(1, uploadId, 2, title, setup.trusted()));
        assertThat(ready(id)).isTrue();

        settings(1);
        assertThat(ready(id)).as("a new k invalidates readiness").isFalse();
        settings(2);
        assertThat(ready(id)).isTrue();

        UUID holder = setup.trusted().getFirst();
        byte[] newKey = TestOwners.bytes(32);
        TestOwners.changeKey(jdbc, holder, newKey);
        assertThat(ready(id)).as("a key change invalidates readiness (FR-CRY-17)").isFalse();
        verify(holder, newKey);
        assertThat(ready(id)).as("the share was sealed to the old key").isFalse();
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares", shares(1, null, 2, title, setup.trusted()));
        assertThat(ready(id)).isTrue();

        UUID added = person("TRUSTED_PERSON");
        assertThat(ready(id)).as("a person who has not accepted gets no share").isTrue();
        byte[] addedKey = TestOwners.bytes(32);
        TestOwners.accept(jdbc, added, addedKey, clock.now());
        assertThat(ready(id)).isTrue();
        verify(added, addedKey);
        assertThat(ready(id)).as("a new verified trusted person needs a share (FR-CRY-08)").isFalse();
        owner.expect(200, "PATCH", "/api/v1/persons/" + added, "{\"roles\":[\"RECIPIENT\"]}");
        assertThat(ready(id)).isTrue();

        owner.expect(200, "PATCH", "/api/v1/persons/" + holder, "{\"roles\":[\"RECIPIENT\"]}");
        assertThat(jdbc.sql("select count(*) from sealed_share where person_id = ?").param(holder)
                .query(Integer.class).single()).as("taking the role away deletes the share").isZero();
        assertThat(ready(id)).isFalse();
    }

    @Test
    void theFirstCommitKeepsTheDefaultKWhenAPersonComesOrGoes() {
        // One trusted person: the default is 1. A second one must not make it 2 behind the owner's back.
        UUID only = verifiedTrusted();
        UUID recipient = person("RECIPIENT");
        assertThat(k()).isEqualTo(1);
        UUID id = capsule(recipient);
        firstCommit(id, 1, List.of(only));
        UUID second = verifiedTrusted();
        assertThat(k()).as("a second trusted person").isEqualTo(1);
        assertThat(owner.expect(200, "GET", "/api/v1/activation/settings", null).toString())
                .as("the other settings keep their defaults").isEqualTo("{\"checkInIntervalDays\":30,"
                        + "\"checkInTime\":\"10:00\",\"timeZone\":\"Asia/Almaty\",\"channels\":[\"TELEGRAM\"],"
                        + "\"k\":1,\"waitingPeriodDays\":7}");
        settings(2);
        assertThat(k()).as("the owner changes it").isEqualTo(2);
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, null, 2, TestOwners.bytes(45), List.of(only, second)));
        assertThat(k()).as("a later commit changes nothing").isEqualTo(2);

        // Two trusted persons: the default is 2. A removal must not make it 1.
        newOwner();
        List<UUID> two = List.of(verifiedTrusted(), verifiedTrusted());
        UUID other = person("RECIPIENT");
        firstCommit(capsule(other), 2, two);
        owner.expect(204, "DELETE", "/api/v1/persons/" + two.get(1), null);
        assertThat(k()).as("one of two trusted persons removed").isEqualTo(2);
    }

    @Test
    void aRefusedCommitKeepsNoK() {
        UUID only = verifiedTrusted();
        UUID id = capsule(person("RECIPIENT"));
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        owner.problem(409, "SHARES_MISMATCH", "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, uploadId, 2, TestOwners.bytes(45), List.of(only, UUID.randomUUID())));
        person("TRUSTED_PERSON");
        assertThat(k()).as("still the default of two trusted persons").isEqualTo(2);
    }

    @Test
    void theTitleChangesOnlyWithTheCurrentVersionAndNoPendingUpload() {
        Setup setup = readyOwner(1, 1);
        UUID id = capsule(setup.recipient());
        String path = "/api/v1/capsules/" + id;
        String title = "{\"encryptedTitle\":\"" + b64(TestOwners.bytes(40)) + "\",\"keyVersion\":1}";
        owner.problem(409, "STALE_VERSION", "PATCH", path, title);
        owner.problem(422, ProblemCodes.INVALID, "PATCH", path,
                "{\"encryptedTitle\":\"" + b64(TestOwners.bytes(40)) + "\"}");
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        owner.expect(204, "PUT", path + "/shares", shares(1, uploadId, 1, TestOwners.bytes(50), setup.trusted()));
        byte[] newTitle = TestOwners.bytes(40);
        assertThat(owner.expect(200, "PATCH", path, "{\"encryptedTitle\":\"" + b64(newTitle) + "\",\"keyVersion\":1}")
                .path("encryptedTitle").asString()).isEqualTo(b64(newTitle));
        expect(201, upload(owner, id, 2, BodyPublishers.ofByteArray(TestOwners.bytes(100))));
        owner.problem(409, "UPLOAD_PENDING", "PATCH", path, title);
    }

    @Test
    void deletingACapsuleDeletesItsContentAndShares() {
        Setup setup = readyOwner(1, 1);
        UUID id = capsule(setup.recipient());
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, uploadId, 1, TestOwners.bytes(50), setup.trusted()));
        owner.expect(204, "DELETE", "/api/v1/capsules/" + id, null);
        owner.problem(404, ProblemCodes.NOT_FOUND, "GET", "/api/v1/capsules/" + id, null);
        owner.problem(404, ProblemCodes.NOT_FOUND, "DELETE", "/api/v1/capsules/" + id, null);
        for (String table : List.of("capsule_content", "capsule_recipient", "share_set", "sealed_share",
                "share_recipient")) {
            assertThat(jdbc.sql("select count(*) from " + table + " where capsule_id = ?").param(id)
                    .query(Integer.class).single()).as(table).isZero();
        }
    }

    @Test
    void deletingTheOwnerDeletesCapsulesAndPersonsButAListedRecipientStaysGuarded() {
        Setup setup = readyOwner(1, 1);
        UUID id = capsule(setup.recipient());
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, uploadId, 1, TestOwners.bytes(50), setup.trusted()));
        // The database still refuses to delete a listed recipient on its own.
        assertThatThrownBy(() -> jdbc.sql("delete from person where id = ?").param(setup.recipient()).update())
                .isInstanceOf(DataIntegrityViolationException.class);
        // What DELETE /account does after the key check (FR-OWN-11).
        jdbc.sql("delete from owner where id = ?").param(owner.owner().id()).update();
        for (String table : List.of("capsule", "person", "activation_settings")) {
            assertThat(jdbc.sql("select count(*) from " + table + " where owner_id = ?").param(owner.owner().id())
                    .query(Integer.class).single()).as(table).isZero();
        }
        assertThat(jdbc.sql("select count(*) from capsule_recipient where capsule_id = ?").param(id)
                .query(Integer.class).single()).isZero();
    }

    // Helpers

    /** An owner with trusted persons who accepted and whose keys the owner verified, k and one recipient. */
    private Setup readyOwner(int trustedPersons, int k) {
        List<UUID> trusted = new ArrayList<>();
        for (int i = 0; i < trustedPersons; i++) {
            UUID personId = person("TRUSTED_PERSON");
            byte[] key = TestOwners.bytes(32);
            TestOwners.accept(jdbc, personId, key, clock.now());
            verify(personId, key);
            trusted.add(personId);
        }
        settings(k);
        return new Setup(trusted, person("RECIPIENT"));
    }

    private record Setup(List<UUID> trusted, UUID recipient) {
    }

    private UUID person(String role) {
        return UUID.fromString(owner.expect(201, "POST", "/api/v1/persons", "{\"roles\":[\"" + role
                + "\"],\"name\":\"P\",\"phone\":\"" + String.format("+7702%07d", nextPhone++) + "\"}")
                .path("personId").asString());
    }

    private void verify(UUID personId, byte[] key) {
        owner.expect(204, "POST", "/api/v1/persons/" + personId + "/verify-key",
                "{\"publicKey\":\"" + b64(key) + "\"}");
    }

    private void settings(int k) {
        owner.expect(200, "PUT", "/api/v1/activation/settings", "{\"checkInIntervalDays\":30,\"checkInTime\":\"10:00\","
                + "\"timeZone\":\"Asia/Almaty\",\"channels\":[\"TELEGRAM\"],\"k\":" + k + ",\"waitingPeriodDays\":7}");
    }

    private int k() {
        return owner.expect(200, "GET", "/api/v1/activation/settings", null).path("k").asInt();
    }

    private UUID verifiedTrusted() {
        UUID personId = person("TRUSTED_PERSON");
        byte[] key = TestOwners.bytes(32);
        TestOwners.accept(jdbc, personId, key, clock.now());
        verify(personId, key);
        return personId;
    }

    private void firstCommit(UUID id, int k, List<UUID> holders) {
        String uploadId = TestHttp.json(expect(201, upload(owner, id, 1, BodyPublishers.ofByteArray(
                TestOwners.bytes(100))))).path("uploadId").asString();
        owner.expect(204, "PUT", "/api/v1/capsules/" + id + "/shares",
                shares(1, uploadId, k, TestOwners.bytes(45), holders));
    }

    private static String recipients(UUID first, UUID second) {
        return "{\"recipientIds\":[\"" + first + "\",\"" + second + "\"]}";
    }

    private UUID capsule(UUID recipient) {
        UUID id = UUID.randomUUID();
        owner.expect(201, "POST", "/api/v1/capsules", create(id, TestOwners.bytes(45), List.of(recipient)));
        return id;
    }

    private boolean ready(UUID id) {
        return owner.expect(200, "GET", "/api/v1/capsules/" + id, null).path("sharesReady").asBoolean();
    }

    private HttpResponse<String> upload(OwnerClient client, UUID id, int keyVersion, BodyPublisher body) {
        String path = "/api/v1/capsules/" + id + "/content";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .headers(client.owner().headers("Content-Type", "application/octet-stream", "X-DL-Key-Version",
                        Integer.toString(keyVersion)))
                .PUT(body).build();
        try {
            HttpResponse<String> response = CLIENT.send(request, BodyHandlers.ofString());
            TestHttp.assertMatchesContract(Method.PUT, path, response);
            return response;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** An upload with exactly the given headers besides the session; the answer is checked against the contract. */
    private HttpResponse<String> rawUpload(String path, byte[] body, String... headers) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .headers(owner.owner().headers(headers)).PUT(BodyPublishers.ofByteArray(body)).build();
        try {
            HttpResponse<String> response = CLIENT.send(request, BodyHandlers.ofString());
            TestHttp.assertMatchesContract(Method.PUT, path, response);
            return response;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private HttpResponse<byte[]> download(UUID id) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/capsules/" + id
                + "/content")).headers(owner.owner().headers()).GET().build();
        try {
            return CLIENT.send(request, BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Sends the bodies to the path at the same moment; the statuses in the order of the bodies. */
    private List<Integer> parallel(String path, String... bodies) {
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
        for (String body : bodies) {
            requests.add(CompletableFuture.supplyAsync(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return owner.send("PUT", path, body);
            }));
        }
        start.countDown();
        return requests.stream().map(CompletableFuture::join).map(HttpResponse::statusCode).toList();
    }

    /** The sealed shares of a share set body, in the order of the trusted persons' IDs. */
    private static List<String> sealedShares(String body) {
        List<JsonNode> shares = new ArrayList<>();
        JsonMapper.builder().build().readTree(body).path("shares").forEach(shares::add);
        return shares.stream().sorted(Comparator.comparing(share -> share.path("trustedPersonId").asString()))
                .map(share -> share.path("sealedShare").asString()).toList();
    }

    private static HttpResponse<String> expect(int status, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return response;
    }

    private static String create(UUID id, byte[] title, List<UUID> recipients) {
        StringBuilder ids = new StringBuilder();
        for (UUID recipient : recipients) {
            ids.append(ids.isEmpty() ? "" : ",").append('"').append(recipient).append('"');
        }
        return "{\"id\":\"" + id + "\",\"encryptedTitle\":\"" + b64(title) + "\",\"ownerWrappedKey\":\""
                + b64(TestOwners.bytes(61)) + "\",\"recipientIds\":[" + ids + "]}";
    }

    private static String shares(int keyVersion, String uploadId, int k, byte[] title, List<UUID> holders) {
        return shares(keyVersion, uploadId, k, title, holders, "");
    }

    /** Shares that name these recipients ({@link TestOwners#recipientKey}). */
    private static String shares(int keyVersion, String uploadId, int k, byte[] title, List<UUID> holders,
            String recipients) {
        StringBuilder shares = new StringBuilder();
        for (UUID holder : holders) {
            shares.append(shares.isEmpty() ? "" : ",").append("{\"trustedPersonId\":\"").append(holder)
                    .append("\",\"sealedShare\":\"").append(b64(TestOwners.bytes(85))).append("\"}");
        }
        return "{\"keyVersion\":" + keyVersion + (uploadId == null ? "" : ",\"uploadId\":\"" + uploadId + "\"")
                + ",\"k\":" + k + ",\"n\":" + holders.size() + ",\"scheme\":\"" + (k == 1 ? "copy" : "shamir")
                + "\",\"encryptedTitle\":\"" + b64(title) + "\",\"ownerWrappedKey\":\"" + b64(TestOwners.bytes(61))
                + "\",\"recipients\":[" + recipients + "],\"shares\":[" + shares + "]}";
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static byte[] sha256(InputStream in) throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (DigestInputStream digesting = new DigestInputStream(in, digest)) {
            digesting.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return digest.digest();
    }

    /** Bytes allocated so far by the request threads of the embedded Tomcat ({@code ...-exec-N}). */
    private static long serverAllocatedBytes() {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long[] ids = Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().contains("-exec-")).mapToLong(Thread::threadId).toArray();
        long total = 0;
        for (long bytes : threads.getThreadAllocatedBytes(ids)) {
            total += Math.max(0, bytes);
        }
        return total;
    }

    /** {@code size} bytes of a repeating pattern, produced on the fly so the test never holds 50 MB. */
    static final class Pattern extends InputStream {

        private final long size;
        private long position;

        Pattern(long size) {
            this.size = size;
        }

        @Override
        public int read() {
            return position < size ? (int) (position++ * 31 % 251) : -1;
        }

        @Override
        public int read(byte[] buffer, int from, int length) {
            if (position >= size) {
                return -1;
            }
            int count = (int) Math.min(length, size - position);
            for (int i = 0; i < count; i++) {
                buffer[from + i] = (byte) (position++ * 31 % 251);
            }
            return count;
        }
    }
}
