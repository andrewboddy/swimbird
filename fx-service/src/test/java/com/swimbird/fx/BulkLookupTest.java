package com.swimbird.fx;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swimbird.fx.dto.BulkRequest;
import com.swimbird.fx.dto.BulkResponse;
import com.swimbird.fx.dto.BulkResultEntry;
import com.swimbird.fx.model.PriceRecord;
import com.swimbird.fx.service.PriceStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class BulkLookupTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    PriceStore store;

    @Autowired
    ObjectMapper mapper;

    @Test
    void bulkReturnsCrossProductOfInstrumentsAndDates() throws Exception {
        List<String> instruments = List.of("AAPL", "MSFT", "GOOGL");
        List<String> dates = List.of("2024-01-15", "2024-02-15", "2024-03-15");

        BulkRequest request = new BulkRequest(instruments, dates);

        MvcResult result = mockMvc.perform(post("/api/prices/bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results.length()").value(9)) // 3 × 3
                .andReturn();

        BulkResponse response = mapper.readValue(result.getResponse().getContentAsString(), BulkResponse.class);
        assertThat(response.results()).hasSize(9);
    }

    @Test
    void bulkMatchesRepeatedPointLookups() throws Exception {
        List<String> instruments = List.of("AAPL", "NVDA");
        List<String> dates = List.of("2024-01-06", "2024-06-10"); // includes a Saturday

        BulkRequest request = new BulkRequest(instruments, dates);

        MvcResult result = mockMvc.perform(post("/api/prices/bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andReturn();

        BulkResponse response = mapper.readValue(result.getResponse().getContentAsString(), BulkResponse.class);

        // Verify each bulk result matches what the point store returns individually.
        for (BulkResultEntry entry : response.results()) {
            if (entry.error() != null) continue;

            LocalDate requested = entry.requestedDate();
            Optional<PriceRecord> point = store.getAsOf(entry.instrument(), requested);
            assertThat(point).isPresent();
            assertThat(entry.effectiveDate()).isEqualTo(point.get().date());
            assertThat(entry.close()).isEqualTo(point.get().close());
        }
    }

    @Test
    void bulkHandlesWeekendDatesAsOf() throws Exception {
        // 2024-01-06 is a Saturday — should fall back to Friday 2024-01-05.
        BulkRequest request = new BulkRequest(
                List.of("AAPL"),
                List.of("2024-01-06")
        );

        mockMvc.perform(post("/api/prices/bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].requestedDate").value("2024-01-06"))
                .andExpect(jsonPath("$.results[0].effectiveDate").value("2024-01-05"))
                .andExpect(jsonPath("$.results[0].error").doesNotExist());
    }

    @Test
    void bulkReturnsErrorEntryForUnknownInstrument() throws Exception {
        BulkRequest request = new BulkRequest(
                List.of("AAPL", "DOESNOTEXIST"),
                List.of("2024-01-02")
        );

        mockMvc.perform(post("/api/prices/bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results.length()").value(2));

        MvcResult result = mockMvc.perform(post("/api/prices/bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andReturn();

        BulkResponse response = mapper.readValue(result.getResponse().getContentAsString(), BulkResponse.class);
        BulkResultEntry errorEntry = response.results().stream()
                .filter(e -> "DOESNOTEXIST".equals(e.instrument()))
                .findFirst()
                .orElseThrow();

        assertThat(errorEntry.error()).isNotBlank();
        assertThat(errorEntry.close()).isNull();
    }

    @Test
    void bulkRejectsBadDateFormat() throws Exception {
        BulkRequest request = new BulkRequest(
                List.of("AAPL"),
                List.of("not-a-date")
        );

        mockMvc.perform(post("/api/prices/bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }
}
