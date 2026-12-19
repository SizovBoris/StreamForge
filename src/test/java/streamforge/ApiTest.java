package streamforge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;

import java.util.UUID;
import java.util.Map;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.net.http.HttpRequest.BodyPublishers;
import static java.net.http.HttpResponse.BodyHandlers;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "integration", matches = "true")
class ApiTest {

    private static final String BASE = "http://127.0.0.1:8787";
    private static final String API = "/api/videos";
    private static final String TITLE = "Тест '); DROP TABLE videos; -- <script>";

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper mapper = new ObjectMapper();

    private String cookie;
    private String viewer;

    @BeforeEach
    void signUp() throws Exception {
        cookie = register();
        viewer = register();
    }

    private HttpResponse<byte[]> account(String action, Map<String, String> data) throws Exception {

        return send(anonymous("/api/" + action)
                .header("Content-Type", "application/json").header("X-StreamForge", "1")
                .POST(BodyPublishers.ofString(mapper.writeValueAsString(data))));
    }

    private String register() throws Exception {

        String email = "sf_art_it_" + UUID.randomUUID() + "@example.test";
        String password = UUID.randomUUID().toString().substring(0, 8);
        var form = Map.of("username", "Одинаковое имя", "password", password, "email", email);
        assertEquals(201, account("register", form).statusCode());
        assertEquals(409, account("register", Map.of(
                "username", "Другой", "password", password, "email", email.toUpperCase())).statusCode());
        assertEquals(401, account("login", Map.of("email", email, "password", password + "x")).statusCode());
        var response = account("login", Map.of("email", email.toUpperCase(), "password", password));
        assertEquals(204, response.statusCode());
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    }

    @Test
    void rejectsShortPasswordsAndUnauthorizedModeration() throws Exception {

        assertEquals(400, account("register", Map.of("username", "Test", "password", "1234567",
                "email", "short@example.test")).statusCode());
        assertEquals(403, send(request("/api/mod/users")).statusCode());
        assertEquals(403, send(request("/api/admin/log")).statusCode());
    }

    private HttpRequest.Builder request(String path) {
        return anonymous(path).header("Cookie", cookie);
    }

    private HttpRequest.Builder other(String path) {
        return anonymous(path).header("Cookie", viewer).header("X-StreamForge", "1");
    }

    private HttpRequest.Builder anonymous(String path) {
        return HttpRequest.newBuilder(URI.create(BASE + path)).timeout(Duration.ofSeconds(10));
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder builder) throws Exception {
        return client.send(builder.build(), BodyHandlers.ofByteArray());
    }

    private String upload(byte[] bytes) throws Exception {

        var response = send(request(API).header("X-StreamForge", "1")
                .header("X-Title", URLEncoder.encode(TITLE, UTF_8)).POST(BodyPublishers.ofByteArray(bytes)));
        assertEquals(202, response.statusCode());
        return mapper.readTree(response.body()).get("id").asText();
    }

    private JsonNode await(String id, int attempt, String status) throws Exception {

        for (int i = 0; i < 120; i++) {
            for (var video : mapper.readTree(send(request(API)).body())) {
                if (video.get("id").asText().equals(id) && video.get("attempt").asInt() == attempt &&
                        video.get("status").asText().equals(status)) {
                    assertEquals(TITLE, video.get("title").asText());
                    return video;
                }
            }
            Thread.sleep(500);
        }
        throw new AssertionError("Timeout waiting for " + status);
    }

    private void delete(String id) throws Exception {
        assertEquals(204, send(request(API + "/" + id).header("X-StreamForge", "1").DELETE()).statusCode());
    }

    @Test
    void rejectsCrossOriginAndUnmarkedWrites() throws Exception {

        assertEquals(401, send(anonymous(API)).statusCode());
        assertEquals(204, send(other("/api/logout").POST(BodyPublishers.noBody())).statusCode());
        assertEquals(401, send(other(API)).statusCode());
        assertEquals(403, send(request(API).POST(BodyPublishers.noBody())).statusCode());
        assertEquals(403, send(request(API).header("Origin", "https://example.org")).statusCode());
    }

    @Test
    void subscriptionsAreUniqueAndCannotTargetSelf() throws Exception {

        String channel = mapper.readTree(send(request("/api/me")).body()).get("id").asText();
        String path = "/api/channels/" + channel + "/subscription";
        assertEquals(400, send(request(path).header("X-StreamForge", "1")
                .PUT(BodyPublishers.noBody())).statusCode());
        for (int i = 0; i < 2; i++) {
            assertEquals(204, send(other(path).PUT(BodyPublishers.noBody())).statusCode());
        }
        var channels = mapper.readTree(send(other("/api/channels")).body()).get("channels");
        var profile = java.util.stream.StreamSupport.stream(channels.spliterator(), false)
                .filter(row -> row.get("id").asText().equals(channel)).findFirst().orElseThrow();
        assertTrue(profile.get("following").asBoolean());
        assertEquals(1, profile.get("followers").asInt());
        assertFalse(profile.has("email"));
        assertEquals(204, send(other(path).DELETE()).statusCode());
    }

    private void checkDetails(String resource) throws Exception {

        var bytes = new java.io.ByteArrayOutputStream();
        var image = new java.awt.image.BufferedImage(1280, 720, java.awt.image.BufferedImage.TYPE_INT_RGB);
        javax.imageio.ImageIO.write(image, "jpeg", bytes);
        String payload = mapper.writeValueAsString(Map.of("title", TITLE, "description", "Первая\nВторая",
                "thumbnail", bytes.toByteArray()));
        String path = resource + "/details";
        assertEquals(404, send(other(path).header("Content-Type", "application/json")
                .PUT(BodyPublishers.ofString(payload))).statusCode());
        assertEquals(204, send(request(path).header("X-StreamForge", "1")
                .header("Content-Type", "application/json").PUT(BodyPublishers.ofString(payload))).statusCode());
        assertEquals(200, send(request(resource + "/thumbnail")).statusCode());
        assertEquals(404, send(other(resource + "/thumbnail")).statusCode());
    }

    private void checkCommunity(String resource, String id) throws Exception {

        for (String action : List.of("VIEW", "VIEW", "LIKE", "LIKE", "SAVE", "REPOST")) {
            assertEquals(204, send(other(resource + "/actions/" + action)
                    .PUT(BodyPublishers.noBody())).statusCode());
        }
        var list = mapper.readTree(send(other(API)).body());
        var video = java.util.stream.StreamSupport.stream(list.spliterator(), false)
                .filter(row -> row.get("id").asText().equals(id)).findFirst().orElseThrow();
        assertEquals(1, video.get("likes").asInt());
        assertEquals(1, video.get("views").asInt());
        assertTrue(video.get("reposted").asBoolean());
        assertTrue(video.get("saved").asBoolean());

        String path = resource + "/comments";
        assertEquals(201, send(other(path).header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(mapper.writeValueAsString(Map.of("body", TITLE))))).statusCode());
        var comment = mapper.readTree(send(request(path)).body()).get(0);
        assertEquals(TITLE, comment.get("body").asText());
        var reply = Map.of("body", "Ответ", "parent", comment.get("id").asText());
        assertEquals(201, send(request(path).header("Content-Type", "application/json")
                .header("X-StreamForge", "1")
                .POST(BodyPublishers.ofString(mapper.writeValueAsString(reply)))).statusCode());
        assertEquals(204, send(other(path + "/" + reply.get("parent")).DELETE()).statusCode());
        var thread = mapper.readTree(send(other(path)).body());
        assertTrue(thread.get(0).get("body").isNull());
        assertEquals("Ответ", thread.get(1).get("body").asText());
        assertEquals(403, send(other(path + "/" + thread.get(1).get("id").asText()).DELETE()).statusCode());
    }

    @Test
    void producesPlayableSegmentsThroughKafka() throws Exception {

        var file = Files.createTempFile("streamforge-", ".mp4");
        try {
            var process = new ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i",
                    "testsrc2=size=320x240:duration=1", "-c:v", "libx264", file.toString()).start();
            assertEquals(0, process.waitFor());
            String id = upload(Files.readAllBytes(file));
            try {
                assertEquals("240p", await(id, 1, "READY").get("qualities").asText());
                String path = "/media/" + id + "/";
                assertEquals(401, send(anonymous(path + "master.m3u8")).statusCode());
                assertEquals(404, send(other(path + "master.m3u8")).statusCode());
                assertFalse(new String(send(other(API)).body(), UTF_8).contains(id));

                String resource = API + "/" + id;
                checkDetails(resource);
                assertEquals(409, send(other(resource + "/publish").header("X-Title", "Fake")
                        .POST(BodyPublishers.noBody())).statusCode());
                assertEquals(204, send(request(resource + "/publish").header("X-Title", "Demo")
                        .header("X-StreamForge", "1").POST(BodyPublishers.noBody())).statusCode());
                assertTrue(new String(send(other(API)).body(), UTF_8).contains(id));
                assertEquals(200, send(other(path + "master.m3u8")).statusCode());
                assertEquals(200, send(other(resource + "/thumbnail")).statusCode());
                checkCommunity(resource, id);
                assertEquals(409, send(other(resource).DELETE()).statusCode());
                assertEquals(409, send(other(resource + "/hide").POST(BodyPublishers.noBody())).statusCode());
                assertEquals(204, send(request(resource + "/hide").header("X-StreamForge", "1")
                        .POST(BodyPublishers.noBody())).statusCode());
                assertEquals(404, send(other(resource + "/thumbnail")).statusCode());
                assertEquals(404, send(other(resource + "/comments")).statusCode());
                assertEquals(404, send(other(resource + "/actions/LIKE").PUT(BodyPublishers.noBody())).statusCode());
                assertFalse(new String(send(other("/api/channels")).body(), UTF_8).contains(id));
                assertEquals(404, send(other(path + "240p-00000.ts")).statusCode());
                assertEquals(404, send(request(path + "source")).statusCode());
                assertEquals(404, send(request(path + "probe.json")).statusCode());
                assertTrue(send(request(path + "240p-00000.ts")).body().length > 188);
                String history = new String(send(request(API + "/" + id + "/history")).body(), UTF_8);
                assertTrue(history.contains("AVAILABLE"));
            }
            finally {
                delete(id);
            }
        }
        finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void acceptsOnlyOneConcurrentRetry() throws Exception {

        String id = upload("broken".getBytes(UTF_8));
        try {
            await(id, 1, "FAILED");
            assertEquals(409, send(other(API + "/" + id + "/retry").header("X-Attempt", "1")
                    .POST(BodyPublishers.noBody())).statusCode());
            var retry = request(API + "/" + id + "/retry").header("X-StreamForge", "1")
                    .header("X-Attempt", "1")
                    .POST(BodyPublishers.noBody()).build();
            var first = client.sendAsync(retry, BodyHandlers.discarding());
            var second = client.sendAsync(retry, BodyHandlers.discarding());
            var codes = Stream.of(first.join(), second.join()).map(HttpResponse::statusCode).sorted().toList();
            assertEquals(List.of(202, 409), codes);
            await(id, 2, "FAILED");
            assertEquals(409, client.send(retry, BodyHandlers.discarding()).statusCode());
        }
        finally {
            delete(id);
        }
    }
}
