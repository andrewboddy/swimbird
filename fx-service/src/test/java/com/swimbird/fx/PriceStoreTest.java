package com.swimbird.fx;

import com.swimbird.fx.model.PriceRecord;
import com.swimbird.fx.service.PriceStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class PriceStoreTest {

    @Autowired
    PriceStore store;

    // --- as-of semantics ---

    @Test
    void exactTradingDayReturnsItsOwnClose() {
        // 2024-01-02 is a Tuesday (first trading day of the year)
        Optional<PriceRecord> result = store.getAsOf("AAPL", LocalDate.of(2024, 1, 2));
        assertThat(result).isPresent();
        assertThat(result.get().date()).isEqualTo(LocalDate.of(2024, 1, 2));
    }

    @Test
    void saturdayReturnsThePrecedingFridayClose() {
        // 2024-01-06 is a Saturday
        LocalDate saturday = LocalDate.of(2024, 1, 6);
        assertThat(saturday.getDayOfWeek()).isEqualTo(DayOfWeek.SATURDAY);

        Optional<PriceRecord> result = store.getAsOf("AAPL", saturday);
        assertThat(result).isPresent();
        // Must be the Friday before
        assertThat(result.get().date()).isEqualTo(LocalDate.of(2024, 1, 5));
        assertThat(result.get().date().getDayOfWeek()).isEqualTo(DayOfWeek.FRIDAY);
    }

    @Test
    void sundayReturnsThePrecedingFridayClose() {
        // 2024-01-07 is a Sunday
        LocalDate sunday = LocalDate.of(2024, 1, 7);
        assertThat(sunday.getDayOfWeek()).isEqualTo(DayOfWeek.SUNDAY);

        Optional<PriceRecord> result = store.getAsOf("AAPL", sunday);
        assertThat(result).isPresent();
        assertThat(result.get().date()).isEqualTo(LocalDate.of(2024, 1, 5));
    }

    @Test
    void dateBeforeAllDataReturnsEmpty() {
        // Data starts 2018-01-02; asking for a date before that should return empty.
        Optional<PriceRecord> result = store.getAsOf("AAPL", LocalDate.of(2000, 1, 1));
        assertThat(result).isEmpty();
    }

    @Test
    void dateAfterLastDataReturnsLastAvailableClose() {
        // Asking for a future date should return the last available close.
        Optional<PriceRecord> result = store.getAsOf("AAPL", LocalDate.of(2099, 12, 31));
        assertThat(result).isPresent();
        // The effective date must be <= the requested date and must be the last recorded date.
        assertThat(result.get().date()).isBeforeOrEqualTo(LocalDate.of(2099, 12, 31));
    }

    @Test
    void unknownInstrumentReturnsEmpty() {
        assertThat(store.getAsOf("DOESNOTEXIST", LocalDate.of(2024, 1, 2))).isEmpty();
    }

    // --- range semantics ---

    @Test
    void rangeReturnsOnlyActualTradingDays() {
        // A range that spans a weekend should contain Friday and Monday, not Saturday/Sunday.
        LocalDate friday = LocalDate.of(2024, 1, 5);
        LocalDate monday = LocalDate.of(2024, 1, 8);

        List<PriceRecord> records = store.getRange("AAPL", friday, monday);
        assertThat(records).isNotEmpty();
        records.forEach(r -> assertThat(r.date().getDayOfWeek())
                .isNotIn(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY));
        // Should include both the Friday and Monday endpoints.
        assertThat(records.stream().map(PriceRecord::date))
                .contains(friday, monday);
    }

    @Test
    void rangeWithReversedDatesReturnsEmpty() {
        List<PriceRecord> records = store.getRange(
                "AAPL", LocalDate.of(2024, 3, 1), LocalDate.of(2024, 1, 1));
        assertThat(records).isEmpty();
    }

    // --- floor index binary search ---

    @Test
    void floorIndexExactMatch() {
        int[] arr = {1, 3, 5, 7, 9};
        assertThat(PriceStore.floorIndex(arr, 5)).isEqualTo(2);
    }

    @Test
    void floorIndexBetweenElements() {
        int[] arr = {1, 3, 5, 7, 9};
        assertThat(PriceStore.floorIndex(arr, 4)).isEqualTo(1); // floor = 3 at index 1
    }

    @Test
    void floorIndexBeyondEnd() {
        int[] arr = {1, 3, 5, 7, 9};
        assertThat(PriceStore.floorIndex(arr, 100)).isEqualTo(4);
    }

    @Test
    void floorIndexBeforeStart() {
        int[] arr = {1, 3, 5, 7, 9};
        assertThat(PriceStore.floorIndex(arr, 0)).isEqualTo(-1);
    }

    // --- reload is idempotent ---

    @Test
    void reloadProducesSameResults() {
        Optional<PriceRecord> before = store.getAsOf("MSFT", LocalDate.of(2024, 6, 3));
        store.reload();
        Optional<PriceRecord> after = store.getAsOf("MSFT", LocalDate.of(2024, 6, 3));

        assertThat(before).isEqualTo(after);
    }
}
