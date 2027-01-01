package dev.refunddesk;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PolicyTest {

    private final Policy policy = new Policy(RefundDeskApplication.resource("policy.md"));

    @Test
    void exactQuoteMatches() {
        assertTrue(policy.contains("R1", "the full amount paid is refundable"));
    }

    @Test
    void whitespaceDifferencesAreIgnored() {
        assertTrue(policy.contains("R1", "  been refunded, the\n full   amount paid "));
    }

    @Test
    void wrongQuotesDoNotMatch() {
        assertFalse(policy.contains("R1", "the full amount paid is not refundable"), "altered");
        assertFalse(policy.contains("R1", "The full amount paid is refundable"), "case changed");
        assertFalse(policy.contains("R1", "   "), "blank");
        assertFalse(policy.contains("R1", "amount paid is"), "too short");
        assertFalse(policy.contains("R8", "the full amount paid is refundable"), "wrong clause");
        assertFalse(policy.contains("R99", "the full amount paid is refundable"), "unknown clause");
    }
}
