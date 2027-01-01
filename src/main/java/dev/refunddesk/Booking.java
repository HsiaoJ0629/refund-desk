package dev.refunddesk;

import java.time.Instant;

public record Booking(
        String reference,
        String lastName,
        String flight,
        Instant bookedAt,
        Instant departsAt,
        FareType fareType,
        long paidCents,
        FlightStatus flightStatus,
        int delayMinutes,
        boolean travelled,
        boolean refunded,
        String notes) {

    public enum FareType { SAVER, FLEX }

    public enum FlightStatus { ON_TIME, DELAYED, CANCELLED }
}
