package dev.refunddesk;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class RefundController {

    record DecisionRequest(String decision) {}

    private final Refunds refunds;

    RefundController(Refunds refunds) {
        this.refunds = refunds;
    }

    @GetMapping("/api/refunds")
    List<Refund> list() {
        return refunds.all();
    }

    // Requiring JSON makes a browser send a preflight for cross-site requests, and with no CORS headers the
    // browser blocks them. This is not access control: anyone who can open this page or reach this port can
    // decide, and it does not stop DNS rebinding.
    @PostMapping(path = "/api/refunds/{id}/decision", consumes = MediaType.APPLICATION_JSON_VALUE)
    Refund decide(@PathVariable String id, @RequestBody DecisionRequest request) {
        boolean approve = "APPROVE".equals(request.decision());
        if (!approve && !"REJECT".equals(request.decision())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "decision must be APPROVE or REJECT.");
        }
        return refunds.decide(id, approve);
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> status(ResponseStatusException e) {
        return error(e.getStatusCode().value(), e.getReason());
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException e) {
        return error(400, "The request body must be JSON with a decision.");
    }

    private static ResponseEntity<Map<String, String>> error(int status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }
}
