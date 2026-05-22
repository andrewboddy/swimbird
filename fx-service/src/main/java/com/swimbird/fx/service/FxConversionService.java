package com.swimbird.fx.service;

import com.swimbird.fx.exception.UnknownCurrencyException;
import com.swimbird.fx.model.InstrumentMetadata;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/**
 * Derives FX conversion rates using the USD-anchored pairs in the snapshot.
 *
 * Every pair in the snapshot has one leg in USD. To convert between two non-USD currencies
 * (e.g. EUR → JPY), we route through USD:
 *   rate(EUR→JPY) = rate(EUR→USD) × rate(USD→JPY)
 *
 * Pair convention from metadata:
 *   base_ccy / quote_ccy = close   →   1 base = close quote
 *   EURUSD: base=EUR, quote=USD  →  1 EUR = close USD
 *   USDJPY: base=USD, quote=JPY  →  1 USD = close JPY
 */
@Service
public class FxConversionService {

    private final PriceStore priceStore;

    // Currency → FX pair symbol where that currency is the base (paired with USD)
    // e.g. EUR → EURUSD, GBP → GBPUSD
    private final Map<String, String> baseCcyPair = new HashMap<>();

    // Currency → FX pair symbol where that currency is the quote (base is USD)
    // e.g. JPY → USDJPY, CHF → USDCHF
    private final Map<String, String> quoteCcyPair = new HashMap<>();

    public FxConversionService(PriceStore priceStore) {
        this.priceStore = priceStore;
    }

    /** Called after PriceStore has loaded so the pair maps can be built from metadata. */
    @jakarta.annotation.PostConstruct
    void buildPairIndex() {
        for (InstrumentMetadata m : priceStore.allMetadata()) {
            if (!"fx".equals(m.type())) continue;
            if ("USD".equals(m.quoteCcy())) {
                // e.g. EURUSD: base=EUR, quote=USD
                baseCcyPair.put(m.baseCcy(), m.symbol());
            } else if ("USD".equals(m.baseCcy())) {
                // e.g. USDJPY: base=USD, quote=JPY
                quoteCcyPair.put(m.quoteCcy(), m.symbol());
            }
            // Pairs between two non-USD currencies are not in this snapshot.
        }
    }

    /**
     * Returns the number of {@code targetCcy} units per 1 {@code sourceCcy} unit, as of {@code date}.
     * Uses as-of semantics: if no FX data exists on that exact date, uses the prior available rate.
     */
    public double getRate(String sourceCcy, String targetCcy, LocalDate date) {
        if (sourceCcy.equals(targetCcy)) return 1.0;
        return toUsd(sourceCcy, date) * fromUsd(targetCcy, date);
    }

    /** Converts {@code price} from {@code sourceCcy} to {@code targetCcy}. */
    public double convert(double price, String sourceCcy, String targetCcy, LocalDate date) {
        return price * getRate(sourceCcy, targetCcy, date);
    }

    /** How many USD is 1 unit of {@code ccy}? */
    private double toUsd(String ccy, LocalDate date) {
        if ("USD".equals(ccy)) return 1.0;

        if (baseCcyPair.containsKey(ccy)) {
            // e.g. EURUSD: 1 EUR = close USD
            return fxClose(baseCcyPair.get(ccy), date);
        }
        if (quoteCcyPair.containsKey(ccy)) {
            // e.g. USDJPY: 1 USD = close JPY  →  1 JPY = 1/close USD
            return 1.0 / fxClose(quoteCcyPair.get(ccy), date);
        }
        throw new UnknownCurrencyException(ccy);
    }

    /** How many units of {@code ccy} is 1 USD? */
    private double fromUsd(String ccy, LocalDate date) {
        if ("USD".equals(ccy)) return 1.0;

        if (quoteCcyPair.containsKey(ccy)) {
            // e.g. USDJPY: 1 USD = close JPY
            return fxClose(quoteCcyPair.get(ccy), date);
        }
        if (baseCcyPair.containsKey(ccy)) {
            // e.g. EURUSD: 1 EUR = close USD  →  1 USD = 1/close EUR
            return 1.0 / fxClose(baseCcyPair.get(ccy), date);
        }
        throw new UnknownCurrencyException(ccy);
    }

    private double fxClose(String pair, LocalDate date) {
        return priceStore.getAsOf(pair, date)
                .orElseThrow(() -> new UnknownCurrencyException(
                        "No FX data for pair " + pair + " as of " + date))
                .close();
    }
}
