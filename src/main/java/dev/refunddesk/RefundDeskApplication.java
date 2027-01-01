package dev.refunddesk;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;

@SpringBootApplication
public class RefundDeskApplication {

    public static void main(String[] args) {
        SpringApplication.run(RefundDeskApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.fixed(Instant.parse("2027-02-01T00:00:00Z"), ZoneOffset.UTC);
    }

    @Bean
    ModelClient modelClient() {
        return modelClient(System.getenv());
    }

    /** Claude by default; LLM_BASE_URL and LLM_MODEL switch to a local or other compatible server. */
    static ModelClient modelClient(Map<String, String> env) {
        String baseUrl = env.get("LLM_BASE_URL");
        return baseUrl == null || baseUrl.isBlank()
                ? new ClaudeModelClient(env.get("ANTHROPIC_API_KEY"))
                : new LocalModelClient(baseUrl, env.get("LLM_MODEL"));
    }

    @Bean
    Policy policy() {
        return new Policy(resource("policy.md"));
    }

    static String resource(String name) {
        try {
            return new ClassPathResource(name).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
