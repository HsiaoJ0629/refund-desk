package dev.refunddesk;

import com.anthropic.errors.AnthropicException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);
    private static final int MAX_MESSAGE_LENGTH = 2000;

    record ChatRequest(String conversationId, String message) {}

    private final SupportAgent agent;

    ChatController(SupportAgent agent) {
        this.agent = agent;
    }

    @PostMapping("/api/chat")
    SupportAgent.Reply chat(@RequestBody ChatRequest request) {
        String message = request.message();
        if (message == null || message.isBlank() || message.length() > MAX_MESSAGE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Please enter a message of at most " + MAX_MESSAGE_LENGTH + " characters.");
        }
        return agent.chat(request.conversationId(), message);
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> status(ResponseStatusException e) {
        return error(e.getStatusCode().value(), e.getReason());
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> missingKey(ClaudeModelClient.MissingKeyException e) {
        return error(503, e.getMessage());
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> apiFailure(AnthropicException e) {
        log.warn("Model API call failed", e);
        return error(502, "The assistant is unavailable right now. Please try again.");
    }

    private static ResponseEntity<Map<String, String>> error(int status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }
}
