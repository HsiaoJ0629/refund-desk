package dev.refunddesk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

// The whole app, not a standalone controller, so the CORS test sees the real configuration. A new context per
// test gives each one its own Refunds.
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class RefundControllerTest {

    private static final String APPROVE = "{\"decision\":\"APPROVE\"}";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private Refunds refunds;
    private MockMvc mvc;
    private String automatic;
    private String pending;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        automatic = refunds.create("LK1016", 50000, "R4").id();
        pending = refunds.create("LK1017", 50001, "R4").id();
    }

    @Test
    void listsInCreationOrder() throws Exception {
        mvc.perform(get("/api/refunds"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(automatic))
                .andExpect(jsonPath("$[0].status").value("APPROVED"))
                .andExpect(jsonPath("$[1].bookingReference").value("LK1017"))
                .andExpect(jsonPath("$[1].amountCents").value(50001))
                .andExpect(jsonPath("$[1].clauseId").value("R4"))
                .andExpect(jsonPath("$[1].status").value("PENDING_APPROVAL"));
    }

    @Test
    void approves() throws Exception {
        decide(pending, APPROVE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(pending))
                .andExpect(jsonPath("$.status").value("APPROVED"));
        assertEquals(Refund.Status.APPROVED, refunds.all().get(1).status());
    }

    @Test
    void rejects() throws Exception {
        decide(pending, "{\"decision\":\"REJECT\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        assertEquals(Refund.Status.REJECTED, refunds.all().get(1).status());
    }

    @Test
    void anInvalidDecisionIs400() throws Exception {
        for (String body : List.of("{}", "{\"decision\":null}", "{\"decision\":\"MAYBE\"}",
                "{\"decision\":\"approve\"}", "{\"decision\":1}", "{\"decision\":")) {
            decide(pending, body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").exists());
        }
        assertPending();
    }

    @Test
    void anUnknownIdIs404() throws Exception {
        decide("nope", APPROVE).andExpect(status().isNotFound()).andExpect(jsonPath("$.error").exists());
    }

    @Test
    void aSecondDecisionIs409() throws Exception {
        decide(pending, APPROVE).andExpect(status().isOk());
        decide(pending, "{\"decision\":\"REJECT\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").exists());
        assertEquals(Refund.Status.APPROVED, refunds.all().get(1).status());
    }

    @Test
    void decidingAnAutomaticallyApprovedRefundIs409() throws Exception {
        decide(automatic, APPROVE).andExpect(status().isConflict());
    }

    @Test
    void anythingButJsonIs415() throws Exception {
        for (MediaType type : List.of(MediaType.TEXT_PLAIN, MediaType.APPLICATION_FORM_URLENCODED)) {
            mvc.perform(post(path(pending)).contentType(type).content(APPROVE))
                    .andExpect(status().isUnsupportedMediaType());
            assertPending();
        }
        mvc.perform(post(path(pending)).content(APPROVE)).andExpect(status().isUnsupportedMediaType());
        assertPending();
    }

    @Test
    void anotherSiteGetsNoCorsHeader() throws Exception {
        mvc.perform(options(path(pending))
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        mvc.perform(post(path(pending)).header("Origin", "https://evil.example")
                        .contentType(MediaType.APPLICATION_JSON).content(APPROVE))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    private static String path(String id) {
        return "/api/refunds/" + id + "/decision";
    }

    private ResultActions decide(String id, String body) throws Exception {
        return mvc.perform(post(path(id)).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void assertPending() {
        assertEquals(Refund.Status.PENDING_APPROVAL, refunds.all().get(1).status());
    }
}
