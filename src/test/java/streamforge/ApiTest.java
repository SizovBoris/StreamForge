package streamforge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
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

    private HttpRequest.Builder request(String path) {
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

        assertEquals(403, send(request(API).POST(BodyPublishers.noBody())).statusCode());
        assertEquals(403, send(request(API).header("Origin", "https://example.org")).statusCode());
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
