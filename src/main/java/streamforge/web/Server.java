package streamforge.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import streamforge.database.VideoRepository;
import streamforge.media.MediaStore;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

import static java.nio.charset.StandardCharsets.UTF_8;

public class Server {

    private static final Set<String> HOSTS = Set.of("localhost:8787", "127.0.0.1:8787");
    private static final Map<String, String> ASSETS = Map.of(
            "/", "text/html; charset=utf-8", "/style.css", "text/css",
            "/icon.svg", "image/svg+xml", "/app.js", "text/javascript", "/hls.min.js", "text/javascript");

    private final ObjectMapper mapper = new ObjectMapper();
    private final Semaphore uploads = new Semaphore(2);
    private final HttpServer server;
    private final VideoRepository videos;
    private final MediaStore store;

    public Server(VideoRepository videos, MediaStore store) throws IOException {

        this.videos = videos;
        this.store = store;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8787), 64);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
    }

    public void start() {
        server.start();
    }

    private void handle(HttpExchange exchange) throws IOException {

        var headers = exchange.getResponseHeaders();
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Cross-Origin-Resource-Policy", "same-origin");
        headers.set("Content-Security-Policy", "default-src 'self'; media-src 'self' blob:; " +
                "worker-src 'self' blob:; frame-ancestors 'none'; base-uri 'none'; object-src 'none'");
        headers.set("Cache-Control", "no-store");

        try {
            route(exchange);
        }
        catch (IllegalArgumentException exception) {
            json(exchange, 400, Map.of("error", "Проверьте файл и название"));
        }
        catch (SQLException exception) {
            json(exchange, 503, Map.of("error", "База данных недоступна"));
        }
        catch (IOException exception) {
            if (exchange.getResponseCode() == -1) {
                json(exchange, 500, Map.of("error", "Ошибка чтения или записи"));
            }
        }
        finally {
            exchange.close();
        }
    }

    private void route(HttpExchange exchange) throws IOException, SQLException {

        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();
        var headers = exchange.getRequestHeaders();
        String host = headers.getFirst("Host");
        String origin = headers.getFirst("Origin");

        if (host == null || !HOSTS.contains(host) || (origin != null && !origin.equals("http://" + host)) ||
                (!method.equals("GET") && !"1".equals(headers.getFirst("X-StreamForge")))) {
            exchange.sendResponseHeaders(403, -1);
            return;
        }

        if (method.equals("GET") && ASSETS.containsKey(path)) {
            String name = path.equals("/") ? "/index.html" : path;
            send(exchange, ASSETS.get(path), getClass().getResourceAsStream("/public" + name));
            return;
        }

        if (path.equals("/api/videos") && method.equals("GET")) {
            json(exchange, 200, videos.list());
            return;
        }
        if (path.equals("/api/videos") && method.equals("POST")) {
            upload(exchange);
            return;
        }

        if (path.matches("/api/videos/[a-f0-9-]{36}(/retry|/history)?")) {

            UUID id = UUID.fromString(path.split("/")[3]);
            if (method.equals("GET") && path.endsWith("/history")) {
                json(exchange, 200, videos.history(id));
                return;
            }
            if (method.equals("POST") && path.endsWith("/retry")) {
                int attempt = Integer.parseInt(headers.getFirst("X-Attempt"));
                exchange.sendResponseHeaders(videos.retry(id, attempt) ? 202 : 409, -1);
                return;
            }
            if (method.equals("DELETE") && path.split("/").length == 4) {
                exchange.sendResponseHeaders(videos.delete(id) ? 204 : 409, -1);
                return;
            }
        }

        if (method.equals("GET") && path.matches(
                "/media/[a-f0-9-]{36}/(poster\\.jpg|master\\.m3u8|[0-9]+p(\\.m3u8|-[0-9]{5}\\.ts))")) {

            String[] parts = path.split("/");
            UUID id = UUID.fromString(parts[2]);
            var file = store.folder(id).resolve(parts[3]);
            if (videos.ready(id) && Files.isRegularFile(file)) {
                String type = path.endsWith(".jpg") ? "image/jpeg" :
                        path.endsWith(".ts") ? "video/mp2t" : "application/vnd.apple.mpegurl";
                send(exchange, type, Files.newInputStream(file));
                return;
            }
        }

        exchange.sendResponseHeaders(404, -1);
    }

    private void upload(HttpExchange exchange) throws IOException, SQLException {

        String name = exchange.getRequestHeaders().getFirst("X-Title");
        String title = name == null ? "" : URLDecoder.decode(name, UTF_8).strip();
        if (title.isBlank() || title.length() > 120 || title.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException();
        }
        if (!uploads.tryAcquire()) {
            exchange.sendResponseHeaders(429, -1);
            return;
        }

        try {
            UUID id = UUID.randomUUID();
            long size = store.save(id, exchange.getRequestBody());
            videos.add(id, title, size);
            json(exchange, 202, Map.of("id", id));
        }
        finally {
            uploads.release();
        }
    }

    private void json(HttpExchange exchange, int code, Object data) throws IOException {

        byte[] bytes = mapper.writeValueAsBytes(data);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(code, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private void send(HttpExchange exchange, String type, InputStream input) throws IOException {

        try (input) {
            exchange.getResponseHeaders().set("Content-Type", type);
            exchange.sendResponseHeaders(200, 0);
            input.transferTo(exchange.getResponseBody());
        }
    }
}
