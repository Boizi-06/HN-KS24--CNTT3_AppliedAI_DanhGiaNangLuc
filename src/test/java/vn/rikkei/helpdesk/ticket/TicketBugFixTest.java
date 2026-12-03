package vn.rikkei.helpdesk.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class TicketBugFixTest {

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

    private Ticket createTicket(String status, String priority, LocalDateTime createdAt, LocalDateTime resolvedAt) {
        Ticket ticket = new Ticket();
        ticket.setCustomerEmail("tester@example.com");
        ticket.setSubject("Test subject");
        ticket.setBody("Test body");
        ticket.setCategory("TECHNICAL");
        ticket.setPriority(priority);
        ticket.setStatus(status);
        ticket.setCreatedAt(createdAt);
        ticket.setResolvedAt(resolvedAt);
        Ticket saved = ticketRepository.saveAndFlush(ticket);
        createdIds.add(saved.getId());
        return saved;
    }

    private String statusBody(String status) {
        return "{\"status\":\"" + status + "\"}";
    }

    @Test
    void b1_newestTicketAppearsFirst() throws Exception {
        LocalDateTime base = LocalDateTime.now().plusYears(10).withNano(0);
        Ticket older = createTicket("OPEN", "MEDIUM", base, null);
        Ticket newer = createTicket("OPEN", "MEDIUM", base.plusHours(2), null);

        MvcResult result = mvc.perform(get("/api/tickets")
                        .param("page", "0")
                        .param("size", "50"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode content = objectMapper.readTree(result.getResponse().getContentAsString()).get("content");
        assertThat(content.size()).isGreaterThanOrEqualTo(2);
        assertThat(content.get(0).get("id").asLong()).isEqualTo(newer.getId());
        assertThat(content.get(1).get("id").asLong()).isEqualTo(older.getId());

        // Verify overall descending ordering invariant across the entire returned page
        for (int i = 0; i < content.size() - 1; i++) {
            LocalDateTime prevCreated = LocalDateTime.parse(content.get(i).get("createdAt").asText());
            LocalDateTime nextCreated = LocalDateTime.parse(content.get(i + 1).get("createdAt").asText());
            long prevId = content.get(i).get("id").asLong();
            long nextId = content.get(i + 1).get("id").asLong();

            assertThat(prevCreated.isAfter(nextCreated) || (prevCreated.equals(nextCreated) && prevId > nextId))
                    .as("Expected descending order by createdAt then id at index %d", i)
                    .isTrue();
        }
    }

    @Test
    void b1_sameCreatedAtSortedByIdDescending() throws Exception {
        LocalDateTime sameTime = LocalDateTime.now().plusYears(10).withNano(0);
        Ticket first = createTicket("OPEN", "HIGH", sameTime, null);
        Ticket second = createTicket("OPEN", "HIGH", sameTime, null);

        assertThat(second.getId()).isGreaterThan(first.getId());

        MvcResult result = mvc.perform(get("/api/tickets")
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode content = objectMapper.readTree(result.getResponse().getContentAsString()).get("content");
        assertThat(content.size()).isGreaterThanOrEqualTo(2);
        assertThat(content.get(0).get("id").asLong()).isEqualTo(second.getId());
        assertThat(content.get(1).get("id").asLong()).isEqualTo(first.getId());
    }

    @Test
    void b1_filterByStatusAndPriorityAndPaginationPreserved() throws Exception {
        LocalDateTime base = LocalDateTime.now().plusYears(10).withNano(0);
        Ticket t1 = createTicket("OPEN", "URGENT", base, null);
        Ticket t2 = createTicket("OPEN", "URGENT", base.plusMinutes(10), null);
        Ticket t3 = createTicket("OPEN", "URGENT", base.plusMinutes(20), null);
        createTicket("IN_PROGRESS", "URGENT", base.plusMinutes(30), null);
        createTicket("OPEN", "LOW", base.plusMinutes(40), null);

        MvcResult page0Result = mvc.perform(get("/api/tickets")
                        .param("status", "OPEN")
                        .param("priority", "URGENT")
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andReturn();

        JsonNode page0 = objectMapper.readTree(page0Result.getResponse().getContentAsString());
        JsonNode content0 = page0.get("content");
        assertThat(content0.size()).isEqualTo(2);
        assertThat(content0.get(0).get("id").asLong()).isEqualTo(t3.getId());
        assertThat(content0.get(1).get("id").asLong()).isEqualTo(t2.getId());
        for (JsonNode item : content0) {
            assertThat(item.get("status").asText()).isEqualTo("OPEN");
            assertThat(item.get("priority").asText()).isEqualTo("URGENT");
        }

        MvcResult page1Result = mvc.perform(get("/api/tickets")
                        .param("status", "OPEN")
                        .param("priority", "URGENT")
                        .param("page", "1")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode content1 = objectMapper.readTree(page1Result.getResponse().getContentAsString()).get("content");
        assertThat(content1.size()).isGreaterThanOrEqualTo(1);
        assertThat(content1.get(0).get("id").asLong()).isEqualTo(t1.getId());
    }

    @Test
    void b2_openToClosedReturns409InvalidTransition() throws Exception {
        Ticket ticket = createTicket("OPEN", "MEDIUM", LocalDateTime.now().withNano(0), null);

        mvc.perform(patch("/api/tickets/{id}/status", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("CLOSED")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_TRANSITION"));

        mvc.perform(get("/api/tickets/{id}", ticket.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.resolvedAt").value(nullValue()));
    }

    @Test
    void b2_otherInvalidTransitionsReturn409InvalidTransition() throws Exception {
        LocalDateTime now = LocalDateTime.now().withNano(0);
        Ticket openTicket = createTicket("OPEN", "LOW", now, null);
        Ticket inProgressTicket = createTicket("IN_PROGRESS", "LOW", now, null);
        Ticket closedTicket = createTicket("CLOSED", "LOW", now, now);

        // OPEN -> RESOLVED
        mvc.perform(patch("/api/tickets/{id}/status", openTicket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("RESOLVED")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_TRANSITION"));

        // IN_PROGRESS -> CLOSED
        mvc.perform(patch("/api/tickets/{id}/status", inProgressTicket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("CLOSED")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_TRANSITION"));

        // IN_PROGRESS -> OPEN
        mvc.perform(patch("/api/tickets/{id}/status", inProgressTicket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("OPEN")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_TRANSITION"));

        // CLOSED -> IN_PROGRESS
        mvc.perform(patch("/api/tickets/{id}/status", closedTicket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("IN_PROGRESS")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_TRANSITION"));

        // CLOSED -> OPEN
        mvc.perform(patch("/api/tickets/{id}/status", closedTicket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("OPEN")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_TRANSITION"));
    }

    @Test
    void b2_openToInProgressSucceeds() throws Exception {
        Ticket ticket = createTicket("OPEN", "HIGH", LocalDateTime.now().withNano(0), null);

        mvc.perform(patch("/api/tickets/{id}/status", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("IN_PROGRESS")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.resolvedAt").value(nullValue()));
    }

    @Test
    void b3_inProgressToResolvedSetsResolvedAt() throws Exception {
        Ticket ticket = createTicket("IN_PROGRESS", "MEDIUM", LocalDateTime.now().minusHours(1).withNano(0), null);
        LocalDateTime before = LocalDateTime.now().withNano(0);

        MvcResult result = mvc.perform(patch("/api/tickets/{id}/status", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("RESOLVED")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andReturn();

        LocalDateTime after = LocalDateTime.now().withNano(0);
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(json.get("resolvedAt").isNull()).isFalse();
        LocalDateTime resolvedAt = LocalDateTime.parse(json.get("resolvedAt").asText());
        assertThat(resolvedAt).isBetween(before.minusSeconds(1), after.plusSeconds(1));

        // Verify persisted in DB
        MvcResult getResult = mvc.perform(get("/api/tickets/{id}", ticket.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andReturn();
        JsonNode persisted = objectMapper.readTree(getResult.getResponse().getContentAsString());
        assertThat(LocalDateTime.parse(persisted.get("resolvedAt").asText())).isEqualTo(resolvedAt);
    }

    @Test
    void b3_resolvedToInProgressResetsResolvedAt() throws Exception {
        LocalDateTime pastResolvedAt = LocalDateTime.now().minusHours(3).withNano(0);
        Ticket ticket = createTicket("RESOLVED", "HIGH", LocalDateTime.now().minusHours(5).withNano(0), pastResolvedAt);

        mvc.perform(patch("/api/tickets/{id}/status", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("IN_PROGRESS")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.resolvedAt").value(nullValue()));

        // Verify persisted as null
        mvc.perform(get("/api/tickets/{id}", ticket.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.resolvedAt").value(nullValue()));
    }

    @Test
    void b3_resolvedToClosedPreservesResolvedAt() throws Exception {
        LocalDateTime originalResolvedAt = LocalDateTime.now().minusHours(5).withNano(0);
        Ticket ticket = createTicket("RESOLVED", "MEDIUM", LocalDateTime.now().minusHours(8).withNano(0), originalResolvedAt);

        MvcResult result = mvc.perform(patch("/api/tickets/{id}/status", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("CLOSED")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(json.get("resolvedAt").isNull()).isFalse();
        assertThat(LocalDateTime.parse(json.get("resolvedAt").asText())).isEqualTo(originalResolvedAt);

        // Verify persisted unchanged
        MvcResult getResult = mvc.perform(get("/api/tickets/{id}", ticket.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andReturn();
        JsonNode persisted = objectMapper.readTree(getResult.getResponse().getContentAsString());
        assertThat(LocalDateTime.parse(persisted.get("resolvedAt").asText())).isEqualTo(originalResolvedAt);
    }
}
