package dev.refunddesk;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.anthropic.errors.AnthropicIoException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

class ChatControllerTest {

    private final JsonMapper json = new JsonMapper();
    private final FakeModelClient model = new FakeModelClient();

    @Test
    void blankAndOverlongMessagesAre400() throws Exception {
        MockMvc mvc = mvc(model);
        send(mvc, null, "   ").andExpect(status().isBadRequest());
        send(mvc, null, "a".repeat(2001)).andExpect(status().isBadRequest());
    }

    @Test
    void unknownConversationIs404() throws Exception {
        send(mvc(model), "nope", "Hello").andExpect(status().isNotFound());
    }

    @Test
    void twentyFirstMessageIs409() throws Exception {
        MockMvc mvc = mvc(model);
        String id = null;
        for (int i = 0; i < 20; i++) {
            model.toolUse("respond", Map.of("kind", "ASK", "message", "Yes?", "citations", List.of()));
            String body = send(mvc, id, "Hello").andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            id = json.readTree(body).get("conversationId").asString();
        }
        send(mvc, id, "One more").andExpect(status().isConflict());
    }

    @Test
    void apiFailureIs502WithoutExceptionDetail() throws Exception {
        model.fail(new AnthropicIoException("secret-detail"));

        send(mvc(model), null, "Hello")
                .andExpect(status().isBadGateway())
                .andExpect(content().string(not(containsString("secret-detail"))))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    void missingKeyIs503AndNamesTheVariable() throws Exception {
        // The real client with a blank key: it builds no SDK client, so it cannot make a paid call.
        send(mvc(new ClaudeModelClient("")), null, "Hello")
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(containsString("ANTHROPIC_API_KEY")));
    }

    private static MockMvc mvc(ModelClient client) {
        Policy policy = new Policy(RefundDeskApplication.resource("policy.md"));
        SupportAgent agent = new SupportAgent(client, new Bookings(), policy, new RefundDeskApplication().clock(),
                new Refunds());
        return MockMvcBuilders.standaloneSetup(new ChatController(agent)).build();
    }

    private ResultActions send(MockMvc mvc, String conversationId, String message) throws Exception {
        var body = json.createObjectNode().put("conversationId", conversationId).put("message", message);
        return mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }
}
