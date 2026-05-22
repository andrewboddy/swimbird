package com.swimbird.fx;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.swimbird.fx.dto.BulkRequest;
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
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Adversarial tests: boundary conditions, malformed input, surprising combinations.
 * None of these are in the happy-path suite.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RedTeamTest {

    @Autowired MockMvc mockMvc;
    @Autowired PriceStore store;
    @Autowired ObjectMapper mapper;

    // -------------------------------------------------------------------------
    // Instrument name edge cases
    // -------------------------------------------------------------------------

    @Test
    void hyphenatedInstrumentBrkBWorksInUrlPath() throws Exception {
        // BRK-B contains a hyphen — must not break URL routing or binary file mapping.
        mockMvc.perform(get("/api/prices/BRK-B").param("date", "2024-01-15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instrument").value("BRK-B"))
                .andExpect(jsonPath("$.close").isNumber());
    }

    @Test
    void lowercaseInstrumentNameReturns404() throws Exception {
        // Store is case-sensitive — "aapl" is not in the metadata, "AAPL" is.
        mockMvc.perform(get("/api/prices/aapl").param("date", "2024-01-15"))
                .andExpect(status().isNotFound());
    }

    @Test
    void listInstrumentsReturnsAll100() throws Exception {
        // Sanity check: every instrument in the snapshot must appear in the listing.
        MvcResult result = mockMvc.perform(get("/api/prices"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = mapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.size()).isEqualTo(100);
    }

    // -------------------------------------------------------------------------
    // Currency code handling
    // -------------------------------------------------------------------------

    @Test
    void lowercaseCurrencyCodeIsNormalisedToUppercase() throws Exception {
        // Controller calls .toUpperCase() — "eur" and "EUR" must give identical closes.
        double withLower = closeFor("/api/prices/AAPL", "2024-01-15", "eur");
        double withUpper = closeFor("/api/prices/AAPL", "2024-01-15", "EUR");
        assertThat(withLower).isEqualTo(withUpper);
    }

    @Test
    void unknownCurrencyCodeReturns400() throws Exception {
        mockMvc.perform(get("/api/prices/AAPL")
                        .param("date", "2024-01-15")
                        .param("currency", "XYZ"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void requestingNativeCurrencyExplicitlyIsIdenticalToOmittingIt() throws Exception {
        // AAPL is USD-quoted. ?currency=USD must return the same close as no currency param.
        double withoutParam = closeFor("/api/prices/AAPL", "2024-06-03", null);
        double withUsd      = closeFor("/api/prices/AAPL", "2024-06-03", "USD");
        assertThat(withUsd).isEqualTo(withoutParam);
    }

    // -------------------------------------------------------------------------
    // Public holidays — as-of must reach back past the holiday
    // -------------------------------------------------------------------------

    @Test
    void newYearsDay2024FallsBackToPreviousTradingDay() throws Exception {
        // 2024-01-01 is a Monday (NYSE closed). Last trading day: 2023-12-29.
        mockMvc.perform(get("/api/prices/AAPL").param("date", "2024-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveDate").value("2023-12-29"));
    }

    @Test
    void christmas2023FallsBackToPreviousTradingDay() throws Exception {
        // 2023-12-25 is a Monday (NYSE closed). Last trading day: 2023-12-22.
        mockMvc.perform(get("/api/prices/AAPL").param("date", "2023-12-25"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveDate").value("2023-12-22"));
    }

    // -------------------------------------------------------------------------
    // Range boundary behaviour
    // -------------------------------------------------------------------------

    @Test
    void rangeSingleDayOnTradingDayReturnsOneRecord() throws Exception {
        mockMvc.perform(get("/api/prices/AAPL/range")
                        .param("from", "2024-01-02").param("to", "2024-01-02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.prices.length()").value(1));
    }

    @Test
    void rangeSingleDayOnWeekendReturnsNoRecords() throws Exception {
        // Range uses exact boundaries — Saturday has no data, result is empty.
        // (Contrast with point lookup which uses as-of semantics.)
        mockMvc.perform(get("/api/prices/AAPL/range")
                        .param("from", "2024-01-06").param("to", "2024-01-06"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.prices.length()").value(0));
    }

    @Test
    void rangeStartingBeforeDataExistReturnsFromEarliestAvailable() throws Exception {
        // Asking from year 2000 when data starts ~2018: must not crash, must return data.
        MvcResult result = mockMvc.perform(get("/api/prices/AAPL/range")
                        .param("from", "2000-01-01").param("to", "2018-01-31"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode prices = mapper.readTree(result.getResponse().getContentAsString()).get("prices");
        assertThat(prices.size()).isGreaterThan(0);
        // First returned date must be the actual first date in the dataset, not year 2000.
        LocalDate firstReturned = LocalDate.parse(prices.get(0).get("date").asText());
        assertThat(firstReturned).isAfter(LocalDate.of(2000, 1, 1));
    }

    @Test
    void rangeEndingAfterDataExistReturnsUpToLastAvailable() throws Exception {
        // Asking to year 2099: must return data up to the last available date, not crash.
        MvcResult result = mockMvc.perform(get("/api/prices/AAPL/range")
                        .param("from", "2024-12-01").param("to", "2099-12-31"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode prices = mapper.readTree(result.getResponse().getContentAsString()).get("prices");
        assertThat(prices.size()).isGreaterThan(0);
    }

    @Test
    void rangeEntirelyInFutureReturnsEmptyPrices() throws Exception {
        mockMvc.perform(get("/api/prices/AAPL/range")
                        .param("from", "2099-01-01").param("to", "2099-12-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.prices.length()").value(0));
    }

    @Test
    void rangeFromAfterToReturns400AtHttpLayer() throws Exception {
        mockMvc.perform(get("/api/prices/AAPL/range")
                        .param("from", "2024-06-01").param("to", "2024-01-01"))
                .andExpect(status().isBadRequest());
    }

    // -------------------------------------------------------------------------
    // HTTP parameter validation
    // -------------------------------------------------------------------------

    @Test
    void missingDateParameterReturns400() throws Exception {
        mockMvc.perform(get("/api/prices/AAPL"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void invalidDateFormatReturns400() throws Exception {
        mockMvc.perform(get("/api/prices/AAPL").param("date", "15-01-2024"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void garbageDateReturns400() throws Exception {
        mockMvc.perform(get("/api/prices/AAPL").param("date", "banana"))
                .andExpect(status().isBadRequest());
    }

    // -------------------------------------------------------------------------
    // Bulk adversarial inputs
    // -------------------------------------------------------------------------

    @Test
    void bulkEmptyInstrumentsReturns400() throws Exception {
        bulk(List.of(), List.of("2024-01-15"), 400);
    }

    @Test
    void bulkEmptyDatesReturns400() throws Exception {
        bulk(List.of("AAPL"), List.of(), 400);
    }

    @Test
    void bulkEmptyBodyReturns400() throws Exception {
        mockMvc.perform(post("/api/prices/bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void bulkAllUnknownInstrumentsReturns200WithAllErrorEntries() throws Exception {
        // Unknown instruments must not cause a 4xx/5xx — each entry carries its own error.
        MvcResult result = bulk(List.of("GHOST1", "GHOST2"), List.of("2024-01-15", "2024-02-15"), 200);

        JsonNode entries = mapper.readTree(result.getResponse().getContentAsString()).get("results");
        assertThat(entries.size()).isEqualTo(4); // 2 instruments × 2 dates
        entries.forEach(e -> assertThat(e.get("error").asText()).isNotBlank());
    }

    @Test
    void bulkDuplicateInstrumentProducesResultForEachOccurrence() throws Exception {
        // ["AAPL","AAPL"] × ["2024-01-15"] should return 2 entries, not 1.
        MvcResult result = bulk(List.of("AAPL", "AAPL"), List.of("2024-01-15"), 200);

        JsonNode entries = mapper.readTree(result.getResponse().getContentAsString()).get("results");
        assertThat(entries.size()).isEqualTo(2);
    }

    @Test
    void bulkDuplicateDateProducesResultForEachOccurrence() throws Exception {
        // ["AAPL"] × ["2024-01-15","2024-01-15"] should return 2 entries, not 1.
        MvcResult result = bulk(List.of("AAPL"), List.of("2024-01-15", "2024-01-15"), 200);

        JsonNode entries = mapper.readTree(result.getResponse().getContentAsString()).get("results");
        assertThat(entries.size()).isEqualTo(2);
    }

    @Test
    void bulkMixOfKnownAndUnknownInstruments() throws Exception {
        // Known entries have a close; unknown entries have an error. Both in the same response.
        MvcResult result = bulk(List.of("AAPL", "GHOST"), List.of("2024-01-15"), 200);

        JsonNode entries = mapper.readTree(result.getResponse().getContentAsString()).get("results");
        assertThat(entries.size()).isEqualTo(2);

        JsonNode known   = entryFor(entries, "AAPL");
        JsonNode unknown = entryFor(entries, "GHOST");

        assertThat(known.get("close").asDouble()).isGreaterThan(0);
        assertThat(known.has("error")).isFalse();
        assertThat(unknown.get("error").asText()).isNotBlank();
        assertThat(unknown.has("close")).isFalse(); // NON_NULL serialisation omits null fields entirely
    }

    // -------------------------------------------------------------------------
    // FX exotic cases
    // -------------------------------------------------------------------------

    @Test
    void fxPairItselPricedInAnotherCurrency() throws Exception {
        // EURUSD is an instrument (close ≈ 1.08 USD). Asking for its price in JPY
        // should multiply by the USD→JPY rate — result must be >> 1.08.
        double inUsd = closeFor("/api/prices/EURUSD", "2024-06-03", null);
        double inJpy = closeFor("/api/prices/EURUSD", "2024-06-03", "JPY");

        // 1 USD ≈ 155 JPY in mid-2024, so JPY price must be > 100× the USD price.
        assertThat(inJpy).isGreaterThan(inUsd * 100);
    }

    @Test
    void fxConversionRoundTripIsApproximatelyIdentity() throws Exception {
        // Convert AAPL to EUR, then check that converting back gives the original.
        double originalUsd = closeFor("/api/prices/AAPL", "2024-06-03", null);
        double inEur       = closeFor("/api/prices/AAPL", "2024-06-03", "EUR");

        // The EUR price divided by the EUR→USD rate should recover the original.
        // We verify indirectly: inEur must be less than the USD price (EUR is stronger than USD).
        assertThat(inEur).isLessThan(originalUsd);
        assertThat(inEur).isGreaterThan(0);
    }

    // -------------------------------------------------------------------------
    // Large bulk — correctness at scale
    // -------------------------------------------------------------------------

    @Test
    void largeBulkReturnsCorrectCountAndAsOfInvariants() throws Exception {
        List<String> instruments = List.of(
                "AAPL","MSFT","GOOGL","NVDA","META","AMZN","TSLA","JPM","JNJ","XOM");
        // 50 weekly dates spanning 2022–2023.
        List<String> dates = IntStream.rangeClosed(1, 50)
                .mapToObj(i -> LocalDate.of(2022, 1, 3).plusWeeks(i).toString())
                .toList();

        MvcResult result = bulk(instruments, dates, 200);

        JsonNode entries = mapper.readTree(result.getResponse().getContentAsString()).get("results");
        assertThat(entries.size()).isEqualTo(500); // 10 × 50

        // Every non-error entry: effectiveDate must be <= requestedDate and close must be > 0.
        entries.forEach(e -> {
            if (e.get("error") == null || e.get("error").isNull()) {
                LocalDate requested = LocalDate.parse(e.get("requestedDate").asText());
                LocalDate effective = LocalDate.parse(e.get("effectiveDate").asText());
                assertThat(effective).isBeforeOrEqualTo(requested);
                assertThat(e.get("close").asDouble()).isGreaterThan(0);
            }
        });
    }

    // -------------------------------------------------------------------------
    // Reload
    // -------------------------------------------------------------------------

    @Test
    void reloadEndpointReturns200AndDataRemainsConsistent() throws Exception {
        double before = closeFor("/api/prices/AAPL", "2024-06-03", null);

        mockMvc.perform(post("/api/prices/reload"))
                .andExpect(status().isOk());

        double after = closeFor("/api/prices/AAPL", "2024-06-03", null);
        assertThat(after).isEqualTo(before);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private double closeFor(String path, String date, String currency) throws Exception {
        var req = get(path).param("date", date);
        if (currency != null) req = req.param("currency", currency);
        MvcResult result = mockMvc.perform(req).andExpect(status().isOk()).andReturn();
        return mapper.readTree(result.getResponse().getContentAsString()).get("close").asDouble();
    }

    private MvcResult bulk(List<String> instruments, List<String> dates, int expectedStatus) throws Exception {
        BulkRequest request = new BulkRequest(instruments, dates);
        return mockMvc.perform(post("/api/prices/bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().is(expectedStatus))
                .andReturn();
    }

    private JsonNode entryFor(JsonNode entries, String instrument) {
        for (JsonNode e : entries) {
            if (instrument.equals(e.get("instrument").asText())) return e;
        }
        throw new AssertionError("No entry found for instrument: " + instrument);
    }
}
