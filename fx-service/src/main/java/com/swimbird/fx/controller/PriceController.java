package com.swimbird.fx.controller;

import com.swimbird.fx.dto.*;
import com.swimbird.fx.exception.InstrumentNotFoundException;
import com.swimbird.fx.exception.NoDataAvailableException;
import com.swimbird.fx.model.InstrumentMetadata;
import com.swimbird.fx.model.PriceRecord;
import com.swimbird.fx.service.FxConversionService;
import com.swimbird.fx.service.PriceStore;
import com.swimbird.fx.service.PriceStore.BulkEntry;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/prices")
public class PriceController {

    private final PriceStore priceStore;
    private final FxConversionService fxService;

    public PriceController(PriceStore priceStore, FxConversionService fxService) {
        this.priceStore = priceStore;
        this.fxService = fxService;
    }

    /**
     * Operation 1 + 3: Point lookup with optional FX conversion.
     *
     * GET /api/prices/{instrument}?date=YYYY-MM-DD[&currency=XXX]
     *
     * If the date is a non-trading day or there's a gap in the data, returns the most recent
     * available close prior to the requested date (as-of semantics).
     * If currency is provided and differs from the instrument's native currency, the close
     * is converted using the FX rate as of the same effective date.
     */
    @GetMapping("/{instrument}")
    public PricePointResponse getPrice(
            @PathVariable String instrument,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) String currency) {

        InstrumentMetadata meta = requireMetadata(instrument);

        PriceRecord record = priceStore.getAsOf(instrument, date)
                .orElseThrow(() -> new NoDataAvailableException(instrument, date));

        String sourceCcy = meta.quoteCcy();
        String targetCcy = currency != null ? currency.toUpperCase() : sourceCcy;

        if (sourceCcy.equals(targetCcy)) {
            return new PricePointResponse(
                    instrument, date, record.date(), record.close(), sourceCcy, null, null);
        }

        double rate = fxService.getRate(sourceCcy, targetCcy, record.date());
        return new PricePointResponse(
                instrument, date, record.date(), record.close() * rate, targetCcy, sourceCcy, rate);
    }

    /**
     * Operation 2: Range lookup.
     *
     * GET /api/prices/{instrument}/range?from=YYYY-MM-DD&to=YYYY-MM-DD
     *
     * Returns all actual trading-day closes in [from, to]. Non-trading days within the range
     * are simply absent from the result — the range endpoints are not as-of expanded.
     */
    @GetMapping("/{instrument}/range")
    public PriceRangeResponse getRange(
            @PathVariable String instrument,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {

        if (from.isAfter(to)) {
            throw new IllegalArgumentException("'from' must not be after 'to'");
        }

        InstrumentMetadata meta = requireMetadata(instrument);
        List<PriceRecord> records = priceStore.getRange(instrument, from, to);

        List<PriceEntry> entries = records.stream()
                .map(r -> new PriceEntry(r.date(), r.close()))
                .toList();

        return new PriceRangeResponse(instrument, from, to, meta.quoteCcy(), entries);
    }

    /**
     * Operation 4: Bulk as-of lookup (cross product of instruments × dates).
     *
     * POST /api/prices/bulk
     * Body: { "instruments": ["AAPL", "MSFT"], "dates": ["2024-01-15", "2024-02-15"] }
     *
     * Returns one entry per (instrument, date) pair. Unknown instruments and dates before
     * any available data have null effectiveDate/close and an error field instead.
     *
     * Bulk is materially faster than repeated point calls because each instrument's date-array
     * is loaded from the map once (not once per date), and all binary searches share the
     * same cache-hot int[] for that instrument.
     */
    @PostMapping("/bulk")
    public BulkResponse getBulk(@RequestBody BulkRequest request) {
        if (request.instruments() == null || request.instruments().isEmpty()) {
            throw new IllegalArgumentException("'instruments' must not be empty");
        }
        if (request.dates() == null || request.dates().isEmpty()) {
            throw new IllegalArgumentException("'dates' must not be empty");
        }

        List<LocalDate> dates;
        try {
            dates = request.dates().stream().map(LocalDate::parse).toList();
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid date in 'dates'. Use YYYY-MM-DD format.");
        }

        // Resolve currency per instrument upfront (map lookup, not per-date).
        List<String> instruments = request.instruments();
        Map<String, String> ccyByInstrument = new java.util.HashMap<>();
        List<BulkResultEntry> errors = new ArrayList<>();

        for (String symbol : instruments) {
            priceStore.findMetadata(symbol).ifPresentOrElse(
                    m -> ccyByInstrument.put(symbol, m.quoteCcy()),
                    () -> {
                        // Collect unknown instruments as errors; exclude from bulk store call.
                        for (LocalDate d : dates) {
                            errors.add(new BulkResultEntry(
                                    symbol, d, null, null, null,
                                    "Unknown instrument: " + symbol));
                        }
                    });
        }

        List<String> knownInstruments = instruments.stream()
                .filter(ccyByInstrument::containsKey)
                .toList();

        List<BulkEntry> storeResults = priceStore.getBulk(knownInstruments, dates);

        List<BulkResultEntry> results = new ArrayList<>(storeResults.size() + errors.size());
        for (BulkEntry e : storeResults) {
            if (e.effectiveDate() == null) {
                results.add(new BulkResultEntry(
                        e.instrument(), e.requestedDate(), null, null, null,
                        "No data available for " + e.instrument() + " on or before " + e.requestedDate()));
            } else {
                results.add(new BulkResultEntry(
                        e.instrument(), e.requestedDate(), e.effectiveDate(),
                        e.close(), ccyByInstrument.get(e.instrument()), null));
            }
        }
        results.addAll(errors);

        return new BulkResponse(results);
    }

    /** Lists all known instruments. */
    @GetMapping
    public List<Map<String, Object>> listInstruments() {
        return priceStore.allMetadata().stream()
                .map(m -> Map.<String, Object>of(
                        "symbol", m.symbol(),
                        "type", m.type(),
                        "currency", m.quoteCcy(),
                        "firstDate", m.firstDate(),
                        "lastDate", m.lastDate()))
                .sorted(java.util.Comparator.comparing(m -> (String) m.get("symbol")))
                .toList();
    }

    /** Triggers an idempotent reload of all CSV data. */
    @PostMapping("/reload")
    public ResponseEntity<Map<String, String>> reload() {
        priceStore.reload();
        return ResponseEntity.ok(Map.of("status", "reloaded"));
    }

    private InstrumentMetadata requireMetadata(String instrument) {
        return priceStore.findMetadata(instrument)
                .orElseThrow(() -> new InstrumentNotFoundException(instrument));
    }
}
