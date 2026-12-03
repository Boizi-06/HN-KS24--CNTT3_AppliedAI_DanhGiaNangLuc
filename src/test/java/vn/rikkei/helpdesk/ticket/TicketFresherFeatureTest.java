package vn.rikkei.helpdesk.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
class TicketFresherFeatureTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TicketRepository ticketRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<Long> createdIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        if (!createdIds.isEmpty()) {
            ticketRepository.deleteAllById(createdIds);
            createdIds.clear();
        }
    }

    private Ticket createTicket(String subject, String status, String priority, String assignee,
                                LocalDateTime createdAt, LocalDateTime resolvedAt) {
        Ticket t = new Ticket();
        t.setCustomerEmail("customer@example.com");
        t.setSubject(subject);
        t.setBody("Body for " + subject);
        t.setCategory("TECHNICAL");
        t.setPriority(priority);
        t.setStatus(status);
        t.setAssignee(assignee);
        t.setCreatedAt(createdAt);
        t.setResolvedAt(resolvedAt);
        Ticket saved = ticketRepository.saveAndFlush(t);
        createdIds.add(saved.getId());
        return saved;
    }

    @Test
    void assign_openTicketTransitionsToInProgressAndLowercasesEmail() throws Exception {
        Ticket ticket = createTicket("Need help", "OPEN", "HIGH", null,
                LocalDateTime.now().minusHours(1).withNano(0), null);

        mvc.perform(post("/api/tickets/{id}/assign", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"CS5@HelpDesk.VN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ticket.getId()))
                .andExpect(jsonPath("$.subject").value("Need help"))
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.assignee").value("cs5@helpdesk.vn"));

        // Verify persisted via GET /api/tickets/{id}
        mvc.perform(get("/api/tickets/{id}", ticket.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.assignee").value("cs5@helpdesk.vn"));
    }

    @Test
    void assign_emailWithSurroundingWhitespaceIsTrimmedAndLowercased() throws Exception {
        Ticket ticket = createTicket("Trim email check", "OPEN", "MEDIUM", null,
                LocalDateTime.now().minusHours(1).withNano(0), null);

        mvc.perform(post("/api/tickets/{id}/assign", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"  CS5@HelpDesk.VN  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ticket.getId()))
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.assignee").value("cs5@helpdesk.vn"));

        mvc.perform(get("/api/tickets/{id}", ticket.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.assignee").value("cs5@helpdesk.vn"));
    }

    @Test
    void assign_inProgressTicketKeepsStatusAndChangesAssignee() throws Exception {
        Ticket ticket = createTicket("In progress ticket", "IN_PROGRESS", "MEDIUM", "cs1@helpdesk.vn",
                LocalDateTime.now().minusHours(2).withNano(0), null);

        mvc.perform(post("/api/tickets/{id}/assign", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"New.Agent@HelpDesk.VN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ticket.getId()))
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.assignee").value("new.agent@helpdesk.vn"));
    }

    @Test
    void assign_resolvedAndClosedTicketsReturn409InvalidState() throws Exception {
        LocalDateTime now = LocalDateTime.now().withNano(0);
        Ticket resolved = createTicket("Resolved ticket", "RESOLVED", "LOW", "cs1@helpdesk.vn", now.minusHours(5), now);
        Ticket closed = createTicket("Closed ticket", "CLOSED", "LOW", "cs1@helpdesk.vn", now.minusHours(10), now.minusHours(2));

        mvc.perform(post("/api/tickets/{id}/assign", resolved.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"cs5@helpdesk.vn\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        mvc.perform(post("/api/tickets/{id}/assign", closed.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"cs5@helpdesk.vn\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        // Verify previous assignee and status remain untouched in DB
        mvc.perform(get("/api/tickets/{id}", resolved.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.assignee").value("cs1@helpdesk.vn"));

        mvc.perform(get("/api/tickets/{id}", closed.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.assignee").value("cs1@helpdesk.vn"));
    }

    @Test
    void assign_nonExistentTicketReturns404NotFound() throws Exception {
        mvc.perform(post("/api/tickets/{id}/assign", 999999L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"cs5@helpdesk.vn\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void assign_invalidOrBlankAssigneeReturns400ValidationFailed() throws Exception {
        Ticket ticket = createTicket("Validation check", "OPEN", "MEDIUM", null,
                LocalDateTime.now().withNano(0), null);

        // Blank email
        mvc.perform(post("/api/tickets/{id}/assign", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0].field").value("assignee"));

        // Invalid format email
        mvc.perform(post("/api/tickets/{id}/assign", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0].field").value("assignee"));

        // Missing field
        mvc.perform(post("/api/tickets/{id}/assign", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0].field").value("assignee"));

        // Exceeds 150 characters (valid email format, 156 chars total)
        String longEmail = "a".repeat(60) + "@" + "b".repeat(50) + "." + "c".repeat(40) + ".com";
        assertThat(longEmail.length()).isGreaterThan(150);
        mvc.perform(post("/api/tickets/{id}/assign", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"" + longEmail + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0].field").value("assignee"));
    }

    @Test
    void slaBreaches_filtersEligibleTicketsChecksFloorBoundaryAndSortsCorrectly() throws Exception {
        LocalDateTime now = LocalDateTime.now().withNano(0);

        // Overdue = 504 - 4 = 500 (smaller ID)
        Ticket urgentBreach = createTicket("Urgent breach", "OPEN", "URGENT", null,
                now.minusHours(504).minusMinutes(30), null);

        // Overdue = 524 - 24 = 500 (same overdue as urgentBreach, larger ID -> must appear after urgentBreach)
        Ticket highBreachTie = createTicket("High breach tie", "IN_PROGRESS", "HIGH", "cs1@helpdesk.vn",
                now.minusHours(524).minusMinutes(45), null);

        // Overdue = 600 - 72 = 528 (highest overdue -> must appear first)
        Ticket mediumHighestOverdue = createTicket("Medium highest", "OPEN", "MEDIUM", null,
                now.minusHours(600).minusMinutes(20), null);

        // Overdue = 568 - 168 = 400
        Ticket lowBreach = createTicket("Low breach", "IN_PROGRESS", "LOW", "cs2@helpdesk.vn",
                now.minusHours(568).minusMinutes(50), null);

        // Boundary: 4h 30m -> floor(hoursOpen) = 4, NOT > 4 (slaHours) -> must NOT breach
        Ticket urgentExactBoundary = createTicket("Urgent boundary", "OPEN", "URGENT", null,
                now.minusHours(4).minusMinutes(30), null);

        // Excluded statuses even if very old
        Ticket resolvedOld = createTicket("Resolved old", "RESOLVED", "URGENT", "cs1@helpdesk.vn",
                now.minusHours(1000), now.minusHours(10));
        Ticket closedOld = createTicket("Closed old", "CLOSED", "URGENT", "cs1@helpdesk.vn",
                now.minusHours(1000), now.minusHours(10));

        assertThat(highBreachTie.getId()).isGreaterThan(urgentBreach.getId());

        MvcResult result = mvc.perform(get("/api/tickets/sla-breaches"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode arr = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(arr.isArray()).isTrue();
        assertThat(arr.size()).isGreaterThanOrEqualTo(4);

        // Filter only tickets created by this test while preserving API response order
        Set<Long> expectedBreachIds = Set.of(
                mediumHighestOverdue.getId(),
                urgentBreach.getId(),
                highBreachTie.getId(),
                lowBreach.getId());
        List<JsonNode> matchedBreaches = new ArrayList<>();
        for (JsonNode item : arr) {
            if (expectedBreachIds.contains(item.get("id").asLong())) {
                matchedBreaches.add(item);
            }
        }

        assertThat(matchedBreaches).hasSize(4);

        // Verify relative ordering of our 4 breaches: (hoursOpen - slaHours) DESC, tie-break id ASC
        assertThat(matchedBreaches.get(0).get("id").asLong()).isEqualTo(mediumHighestOverdue.getId());
        assertThat(matchedBreaches.get(0).get("subject").asText()).isEqualTo("Medium highest");
        assertThat(matchedBreaches.get(0).get("priority").asText()).isEqualTo("MEDIUM");
        assertThat(matchedBreaches.get(0).get("status").asText()).isEqualTo("OPEN");
        assertThat(matchedBreaches.get(0).get("hoursOpen").asLong()).isEqualTo(600L);
        assertThat(matchedBreaches.get(0).get("slaHours").asInt()).isEqualTo(72);
        assertThat(matchedBreaches.get(0).hasNonNull("createdAt")).isTrue();

        assertThat(matchedBreaches.get(1).get("id").asLong()).isEqualTo(urgentBreach.getId());
        assertThat(matchedBreaches.get(1).get("hoursOpen").asLong()).isEqualTo(504L);
        assertThat(matchedBreaches.get(1).get("slaHours").asInt()).isEqualTo(4);

        assertThat(matchedBreaches.get(2).get("id").asLong()).isEqualTo(highBreachTie.getId());
        assertThat(matchedBreaches.get(2).get("hoursOpen").asLong()).isEqualTo(524L);
        assertThat(matchedBreaches.get(2).get("slaHours").asInt()).isEqualTo(24);

        assertThat(matchedBreaches.get(3).get("id").asLong()).isEqualTo(lowBreach.getId());
        assertThat(matchedBreaches.get(3).get("hoursOpen").asLong()).isEqualTo(568L);
        assertThat(matchedBreaches.get(3).get("slaHours").asInt()).isEqualTo(168);

        // Verify non-breaching and excluded statuses are absent & global ordering invariant holds
        List<Long> returnedIds = new ArrayList<>();
        for (int i = 0; i < arr.size(); i++) {
            JsonNode item = arr.get(i);
            returnedIds.add(item.get("id").asLong());
            assertThat(item.get("status").asText()).isIn("OPEN", "IN_PROGRESS");
            assertThat(item.get("hoursOpen").asLong()).isGreaterThan(item.get("slaHours").asLong());

            if (i > 0) {
                JsonNode prev = arr.get(i - 1);
                long prevOverdue = prev.get("hoursOpen").asLong() - prev.get("slaHours").asLong();
                long currOverdue = item.get("hoursOpen").asLong() - item.get("slaHours").asLong();
                long prevId = prev.get("id").asLong();
                long currId = item.get("id").asLong();
                assertThat(prevOverdue > currOverdue || (prevOverdue == currOverdue && prevId < currId))
                        .as("Expected (hoursOpen - slaHours) DESC then id ASC at index %d", i)
                        .isTrue();
            }
        }

        assertThat(returnedIds).doesNotContain(
                urgentExactBoundary.getId(),
                resolvedOld.getId(),
                closedOld.getId());
    }

    @Test
    void slaBreaches_checksExactHourBoundariesForHighMediumAndLow() throws Exception {
        LocalDateTime now = LocalDateTime.now().withNano(0);

        // At exact SLA hour (floor): hoursOpen == slaHours -> NOT a breach
        Ticket highNotBreach = createTicket("High boundary", "OPEN", "HIGH", null,
                now.minusHours(24).minusMinutes(30), null);
        Ticket mediumNotBreach = createTicket("Medium boundary", "IN_PROGRESS", "MEDIUM", "cs1@helpdesk.vn",
                now.minusHours(72).minusMinutes(30), null);
        Ticket lowNotBreach = createTicket("Low boundary", "OPEN", "LOW", null,
                now.minusHours(168).minusMinutes(30), null);

        // Just over SLA hour: hoursOpen == slaHours + 1 -> BREACH (overdue = 1h each)
        Ticket highBreach = createTicket("High over 1h", "OPEN", "HIGH", null,
                now.minusHours(25).minusMinutes(30), null);
        Ticket mediumBreach = createTicket("Medium over 1h", "IN_PROGRESS", "MEDIUM", "cs1@helpdesk.vn",
                now.minusHours(73).minusMinutes(30), null);
        Ticket lowBreach = createTicket("Low over 1h", "OPEN", "LOW", null,
                now.minusHours(169).minusMinutes(30), null);

        MvcResult result = mvc.perform(get("/api/tickets/sla-breaches"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode arr = objectMapper.readTree(result.getResponse().getContentAsString());
        List<Long> returnedIds = new ArrayList<>();
        List<JsonNode> matched = new ArrayList<>();
        Set<Long> targetBreachIds = Set.of(highBreach.getId(), mediumBreach.getId(), lowBreach.getId());
        for (JsonNode item : arr) {
            long id = item.get("id").asLong();
            returnedIds.add(id);
            if (targetBreachIds.contains(id)) {
                matched.add(item);
            }
        }

        assertThat(returnedIds).doesNotContain(
                highNotBreach.getId(),
                mediumNotBreach.getId(),
                lowNotBreach.getId());

        // All 3 breach by 1h -> must appear in id ASC order
        assertThat(matched).hasSize(3);
        assertThat(matched.get(0).get("id").asLong()).isEqualTo(highBreach.getId());
        assertThat(matched.get(0).get("hoursOpen").asLong()).isEqualTo(25L);
        assertThat(matched.get(0).get("slaHours").asInt()).isEqualTo(24);

        assertThat(matched.get(1).get("id").asLong()).isEqualTo(mediumBreach.getId());
        assertThat(matched.get(1).get("hoursOpen").asLong()).isEqualTo(73L);
        assertThat(matched.get(1).get("slaHours").asInt()).isEqualTo(72);

        assertThat(matched.get(2).get("id").asLong()).isEqualTo(lowBreach.getId());
        assertThat(matched.get(2).get("hoursOpen").asLong()).isEqualTo(169L);
        assertThat(matched.get(2).get("slaHours").asInt()).isEqualTo(168);
    }

    @Test
    @Transactional
    void slaBreaches_returnsEmptyListWhenNoTicketBreachesSla() throws Exception {
        ticketRepository.deleteAll();
        ticketRepository.flush();

        LocalDateTime now = LocalDateTime.now().withNano(0);
        // Active ticket within SLA
        createTicket("Fresh urgent", "OPEN", "URGENT", null, now.minusHours(2), null);
        // Old ticket but RESOLVED (excluded from SLA breaches)
        createTicket("Old resolved", "RESOLVED", "URGENT", "cs1@helpdesk.vn", now.minusHours(100), now);

        mvc.perform(get("/api/tickets/sla-breaches"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void stats_returnsDynamicCountsAndAlwaysIncludesAllStatusAndPriorityKeys() throws Exception {
        MvcResult beforeRes = mvc.perform(get("/api/tickets/stats"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode before = objectMapper.readTree(beforeRes.getResponse().getContentAsString());

        long beforeTotal = before.get("total").asLong();
        JsonNode beforeStatus = before.get("byStatus");
        JsonNode beforePriority = before.get("byPriority");

        for (String statusKey : List.of("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED")) {
            assertThat(beforeStatus.has(statusKey)).isTrue();
        }
        for (String priorityKey : List.of("LOW", "MEDIUM", "HIGH", "URGENT")) {
            assertThat(beforePriority.has(priorityKey)).isTrue();
        }

        LocalDateTime now = LocalDateTime.now().withNano(0);
        createTicket("Stat 1", "OPEN", "URGENT", null, now, null);
        createTicket("Stat 2", "IN_PROGRESS", "HIGH", "cs1@helpdesk.vn", now, null);
        createTicket("Stat 3", "CLOSED", "LOW", "cs2@helpdesk.vn", now.minusHours(2), now);

        MvcResult afterRes = mvc.perform(get("/api/tickets/stats"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode after = objectMapper.readTree(afterRes.getResponse().getContentAsString());

        assertThat(after.get("total").asLong()).isEqualTo(beforeTotal + 3);
        assertThat(after.get("byStatus").get("OPEN").asLong()).isEqualTo(beforeStatus.get("OPEN").asLong() + 1);
        assertThat(after.get("byStatus").get("IN_PROGRESS").asLong()).isEqualTo(beforeStatus.get("IN_PROGRESS").asLong() + 1);
        assertThat(after.get("byStatus").get("RESOLVED").asLong()).isEqualTo(beforeStatus.get("RESOLVED").asLong());
        assertThat(after.get("byStatus").get("CLOSED").asLong()).isEqualTo(beforeStatus.get("CLOSED").asLong() + 1);

        assertThat(after.get("byPriority").get("LOW").asLong()).isEqualTo(beforePriority.get("LOW").asLong() + 1);
        assertThat(after.get("byPriority").get("MEDIUM").asLong()).isEqualTo(beforePriority.get("MEDIUM").asLong());
        assertThat(after.get("byPriority").get("HIGH").asLong()).isEqualTo(beforePriority.get("HIGH").asLong() + 1);
        assertThat(after.get("byPriority").get("URGENT").asLong()).isEqualTo(beforePriority.get("URGENT").asLong() + 1);
    }

    @Test
    @Transactional
    void stats_returnsAllZeroKeysWhenDatabaseIsEmpty() throws Exception {
        ticketRepository.deleteAll();
        ticketRepository.flush();

        mvc.perform(get("/api/tickets/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.byStatus.OPEN").value(0))
                .andExpect(jsonPath("$.byStatus.IN_PROGRESS").value(0))
                .andExpect(jsonPath("$.byStatus.RESOLVED").value(0))
                .andExpect(jsonPath("$.byStatus.CLOSED").value(0))
                .andExpect(jsonPath("$.byPriority.LOW").value(0))
                .andExpect(jsonPath("$.byPriority.MEDIUM").value(0))
                .andExpect(jsonPath("$.byPriority.HIGH").value(0))
                .andExpect(jsonPath("$.byPriority.URGENT").value(0));
    }
}
