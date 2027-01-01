package dev.refunddesk;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class RefundsTest {

    private static final int RACES = 500;

    @Test
    void fiftyThousandCentsIsApproved() {
        assertEquals(Refund.Status.APPROVED, new Refunds().create("LK1016", 50000, "R4").status());
    }

    @Test
    void oneCentMoreIsPending() {
        assertEquals(Refund.Status.PENDING_APPROVAL, new Refunds().create("LK1017", 50001, "R4").status());
    }

    @Test
    void aDecisionKeepsCreationOrder() {
        Refunds refunds = new Refunds();
        String first = refunds.create("LK1017", 50001, "R4").id();
        refunds.create("LK1016", 50000, "R4");

        refunds.decide(first, true);

        assertEquals(List.of("LK1017", "LK1016"), refunds.all().stream().map(Refund::bookingReference).toList());
    }

    @Test
    void simultaneousCreatesForOneBookingGiveOneRecord() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < RACES; i++) {
                Refunds refunds = new Refunds();
                List<Refund> results = race(pool, () -> refunds.create("LK1017", 50001, "R4"));

                assertEquals(results.get(0).id(), results.get(1).id());
                assertEquals(1, refunds.all().size());
            }
        }
    }

    @Test
    void simultaneousDecisionsGiveOneSuccessAndOneAlreadyDecided() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < RACES; i++) {
                Refunds refunds = new Refunds();
                String id = refunds.create("LK1017", 50001, "R4").id();

                List<String> results = race(pool, () -> {
                    try {
                        refunds.decide(id, true);
                        return "decided";
                    } catch (ResponseStatusException e) {
                        return e.getStatusCode().toString();
                    }
                });

                assertEquals(List.of("409 CONFLICT", "decided"), results.stream().sorted().toList());
            }
        }
    }

    /** Runs the task on two threads that are released together. */
    private static <T> List<T> race(ExecutorService pool, Callable<T> task) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        Callable<T> held = () -> {
            start.await(10, TimeUnit.SECONDS);
            return task.call();
        };
        List<T> results = new ArrayList<>();
        for (Future<T> future : pool.invokeAll(List.of(held, held), 10, TimeUnit.SECONDS)) {
            results.add(future.get());
        }
        return results;
    }
}
