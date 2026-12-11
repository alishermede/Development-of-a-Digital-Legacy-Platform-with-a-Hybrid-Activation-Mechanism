package kz.dlp.telegramcompat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.telegram.telegrambots.meta.TelegramUrl;

/** Local stand-in for api.telegram.org: no real token, no network. */
final class FakeBotApi {

    static final String CONTACT_UPDATE = """
            {"update_id":1,"message":{"message_id":5,"date":1765370000,
             "chat":{"id":111,"type":"private","first_name":"A"},
             "from":{"id":111,"is_bot":false,"first_name":"A","language_code":"ru"},
             "contact":{"phone_number":"+70000000001","first_name":"A","user_id":111}}}""";

    static final String CALLBACK_UPDATE = """
            {"update_id":2,"callback_query":{"id":"cb1","chat_instance":"x","data":"checkin:ok",
             "from":{"id":111,"is_bot":false,"first_name":"A"},
             "message":{"message_id":6,"date":1765370000,"chat":{"id":111,"type":"private"},"text":"Are you OK?"}}}""";

    final List<String> calls = new CopyOnWriteArrayList<>();
    private final AtomicBoolean updatesSent = new AtomicBoolean();
    private final HttpServer server;

    FakeBotApi() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
    }

    TelegramUrl url() {
        return new TelegramUrl("http", "127.0.0.1", server.getAddress().getPort(), false);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        // Bot API method names are case-insensitive; the library sends them in lower case.
        String method = path.substring(path.lastIndexOf('/') + 1).toLowerCase(java.util.Locale.ROOT);
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        calls.add(method + " " + body);

        int status = 200;
        String response;
        switch (method) {
            case "getupdates" -> {
                if (updatesSent.compareAndSet(false, true)) {
                    response = "{\"ok\":true,\"result\":[" + CONTACT_UPDATE + "," + CALLBACK_UPDATE + "]}";
                } else {
                    sleep();
                    response = "{\"ok\":true,\"result\":[]}";
                }
            }
            case "sendmessage" -> {
                if (body.contains("\"chat_id\":\"429\"")) {
                    status = 429;
                    response = "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests: retry after 3\","
                            + "\"parameters\":{\"retry_after\":3}}";
                } else {
                    response = "{\"ok\":true,\"result\":{\"message_id\":10,\"date\":1765370001,"
                            + "\"chat\":{\"id\":111,\"type\":\"private\"},\"text\":\"ok\"}}";
                }
            }
            default -> response = "{\"ok\":true,\"result\":true}";
        }
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void sleep() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
