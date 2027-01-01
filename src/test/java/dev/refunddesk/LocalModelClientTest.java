package dev.refunddesk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class LocalModelClientTest {

    @Test
    void claudeIsTheDefaultAndABaseUrlSwitchesToTheLocalModel() {
        assertInstanceOf(ClaudeModelClient.class, RefundDeskApplication.modelClient(Map.of()));
        assertInstanceOf(ClaudeModelClient.class, RefundDeskApplication.modelClient(Map.of("LLM_BASE_URL", " ")));
        assertInstanceOf(LocalModelClient.class, RefundDeskApplication.modelClient(
                Map.of("LLM_BASE_URL", "http://127.0.0.1:1", "LLM_MODEL", "m")));
    }

    @Test
    void aBaseUrlWithoutAModelNamesTheMissingVariable() {
        var error = assertThrows(IllegalStateException.class,
                () -> RefundDeskApplication.modelClient(Map.of("LLM_BASE_URL", "http://127.0.0.1:1")));
        assertTrue(error.getMessage().contains("LLM_MODEL"));
    }

    @Test
    void theRequestNamesTheLocalModelAndNeverCarriesTheAnthropicKey() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> headers = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/messages", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            headers.set(exchange.getRequestHeaders().entrySet().toString());
            byte[] reply = """
                    {"id":"msg_1","type":"message","role":"assistant","model":"my-model","stop_reason":"tool_use",
                     "content":[{"type":"tool_use","id":"call_1","name":"respond",
                                 "input":{"kind":"ASK","message":"Which booking?","citations":[]}}],
                     "usage":{"input_tokens":1,"output_tokens":1}}""".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();
        try {
            ModelClient client = RefundDeskApplication.modelClient(Map.of(
                    "LLM_BASE_URL", "http://127.0.0.1:" + server.getAddress().getPort(),
                    "LLM_MODEL", "my-model", "ANTHROPIC_API_KEY", "a-real-secret"));
            RefundDeskApplication app = new RefundDeskApplication();
            SupportAgent agent = new SupportAgent(client, new Bookings(), app.policy(), app.clock(), new Refunds());

            assertEquals("Which booking?", agent.chat(null, "Hello").message());
        } finally {
            server.stop(0);
        }
        JsonNode sent = new JsonMapper().readTree(body.get());
        assertEquals("my-model", sent.get("model").asString());
        assertEquals("disabled", sent.get("thinking").get("type").asString());
        assertEquals(List.of("lookup_booking", "respond"),
                sent.get("tools").valueStream().map(tool -> tool.get("name").asString()).toList());
        assertFalse(headers.get().contains("a-real-secret"));
        assertFalse(body.get().contains("a-real-secret"));
    }
}
