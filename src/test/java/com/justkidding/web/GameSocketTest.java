package com.justkidding.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs the real server, with the sample questions. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "justkidding.questions-file=")
class GameSocketTest {
    @Value("${local.server.port}")
    private int port;
    @Autowired
    private JsonMapper mapper;

    private final class Browser extends TextWebSocketHandler {
        final BlockingQueue<JsonNode> received = new LinkedBlockingQueue<>();
        final WebSocketSession session;

        Browser() throws Exception {
            session = new StandardWebSocketClient().execute(this, "ws://localhost:" + port + "/ws")
                .get(5, TimeUnit.SECONDS);
        }

        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) {
            received.add(mapper.readTree(message.getPayload()));
        }

        void send(Map<String, ?> message) throws Exception {
            session.sendMessage(new TextMessage(mapper.writeValueAsString(message)));
        }

        JsonNode await(Predicate<JsonNode> wanted) throws Exception {
            while (true) {
                JsonNode message = received.poll(5, TimeUnit.SECONDS);
                assertThat(message).as("a message from the server").isNotNull();
                if (wanted.test(message)) return message;
            }
        }

        JsonNode await(String type) throws Exception {
            return await(message -> message.path("type").asString().equals(type));
        }

        JsonNode awaitPhase(String phase) throws Exception {
            return await(message -> message.path("room").path("phase").asString().equals(phase)).get("room");
        }
    }

    @Test
    void playsARound() throws Exception {
        Browser ann = new Browser();
        ann.send(Map.of("type", "create", "name", "Ann"));
        String code = ann.await("joined").get("code").asString();
        Browser bob = new Browser();
        bob.send(Map.of("type", "join", "name", "Bob", "code", code.toLowerCase()));
        bob.await("joined");

        ann.send(Map.of("type", "start"));
        bob.awaitPhase("WRITING");
        ann.send(Map.of("type", "answer", "text", "fake from Ann"));
        bob.send(Map.of("type", "answer", "text", "fake from Bob"));

        for (Browser browser : new Browser[] {ann, bob}) {
            JsonNode room = browser.awaitPhase("VOTING");
            assertThat(room.get("options")).hasSize(3);
            for (JsonNode option : room.get("options")) {
                assertThat(option.get("truth").isNull()).isTrue();
                if (!option.get("text").asString().startsWith("Fake from")) {
                    browser.send(Map.of("type", "vote", "option", option.get("id").asInt()));
                }
            }
        }
        for (JsonNode player : bob.awaitPhase("REVEAL").get("players")) {
            assertThat(player.get("score").asInt()).isEqualTo(2);
        }
    }

    @Test
    void takesTheSameSeatAgain() throws Exception {
        Browser first = new Browser();
        first.send(Map.of("type", "create", "name", "Ann"));
        String token = first.await("joined").get("token").asString();

        Browser other = new Browser();
        other.send(Map.of("type", "resume", "token", token, "onlyIfFree", true));
        other.await("noSession");
        other.send(Map.of("type", "resume", "token", token));
        assertThat(other.await("state").get("room").get("players")).hasSize(1);
        first.await("replaced");
    }

    @Test
    void reopensARoomThatIsGoneWithTheSameCode() throws Exception {
        Browser ann = new Browser();
        ann.send(Map.of("type", "reopen", "name", "Ann", "code", "GNEW"));
        assertThat(ann.await("joined").get("code").asString()).isEqualTo("GNEW");
        Browser bob = new Browser();
        bob.send(Map.of("type", "reopen", "name", "Bob", "code", "GNEW"));
        assertThat(bob.await("state").get("room").get("players")).hasSize(2);
        Browser nonsense = new Browser();
        nonsense.send(Map.of("type", "reopen", "name", "Eve", "code", "<b>!"));
        nonsense.await("error");
    }

    @Test
    void survivesNonsense() throws Exception {
        Browser browser = new Browser();
        for (String nonsense : new String[] {"", "null", "[]", "{", "{\"type\":\"vote\"}", "{\"type\":\"settings\",\"settings\":{}}"}) {
            browser.session.sendMessage(new TextMessage(nonsense));
            browser.await("error");
        }
        browser.send(Map.of("type", "ping"));
        browser.await("pong");
    }

    private HttpResponse<byte[]> request(String method, String path, String token, byte[] body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("X-Seat-Token", token).method(method, HttpRequest.BodyPublishers.ofByteArray(body)).build(),
            HttpResponse.BodyHandlers.ofByteArray());
    }

    @Test
    void showsFacesUntilTheirPlayerLeaves() throws Exception {
        Browser ann = new Browser();
        ann.send(Map.of("type", "create", "name", "Ann"));
        String token = ann.await("joined").get("token").asString();
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2, 3};

        assertThat(request("PUT", "/face", "wrong", jpeg).statusCode()).isEqualTo(400);
        assertThat(request("PUT", "/face", token, "<svg>".getBytes()).statusCode()).isEqualTo(400);
        assertThat(request("PUT", "/face", token, new byte[FaceController.MAX_BYTES + 1]).statusCode()).isEqualTo(400);
        assertThat(request("PUT", "/face", token, jpeg).statusCode()).isEqualTo(204);

        String face = ann.await(message -> message.at("/room/players/0/face").isString())
            .at("/room/players/0/face").asString();
        HttpResponse<byte[]> shown = request("GET", "/faces/" + face, "", new byte[0]);
        assertThat(shown.body()).isEqualTo(jpeg);
        assertThat(shown.headers().firstValue("Content-Type")).contains("image/jpeg");

        ann.send(Map.of("type", "leave"));
        ann.await("left");
        Thread.sleep(2500);
        assertThat(request("GET", "/faces/" + face, "", new byte[0]).statusCode()).isEqualTo(404);
    }

    @Test
    void servesThePage() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-cache");
        assertThat(response.body()).contains("<title>Just Kidding!</title>");
    }

    @Test
    void hasALinkPreviewBehindAProxy() throws Exception {
        HttpResponse<String> page = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/"))
                .header("X-Forwarded-Proto", "https").header("X-Forwarded-Host", "game.example").header("X-Forwarded-Port", "443")
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(page.body()).contains("content=\"https://game.example/preview.png\"");

        HttpResponse<byte[]> image = request("GET", "/preview.png", "", new byte[0]);
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("Content-Type")).contains("image/png");
    }
}
