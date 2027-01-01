package dev.refunddesk;

import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
class Bookings {

    private final List<Booking> all = new JsonMapper()
            .readValue(RefundDeskApplication.resource("bookings.json"), new TypeReference<List<Booking>>() {});

    Optional<Booking> find(String reference, String lastName) {
        return all.stream()
                .filter(b -> b.reference().equalsIgnoreCase(reference.strip())
                        && b.lastName().equalsIgnoreCase(lastName.strip()))
                .findFirst();
    }
}
