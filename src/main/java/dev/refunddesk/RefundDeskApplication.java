package dev.refunddesk;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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
        return new ClaudeModelClient(System.getenv("ANTHROPIC_API_KEY"));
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
