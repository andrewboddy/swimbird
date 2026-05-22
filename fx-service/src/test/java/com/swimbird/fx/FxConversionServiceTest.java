package com.swimbird.fx;

import com.swimbird.fx.exception.UnknownCurrencyException;
import com.swimbird.fx.service.FxConversionService;
import com.swimbird.fx.service.PriceStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
class FxConversionServiceTest {

    @Autowired
    FxConversionService fxService;

    @Autowired
    PriceStore store;

    private static final LocalDate DATE = LocalDate.of(2024, 6, 3); // a Monday

    @Test
    void sameToSameCurrencyIsOne() {
        assertThat(fxService.getRate("USD", "USD", DATE)).isEqualTo(1.0);
        assertThat(fxService.getRate("EUR", "EUR", DATE)).isEqualTo(1.0);
        assertThat(fxService.getRate("JPY", "JPY", DATE)).isEqualTo(1.0);
    }

    @Test
    void usdToEurUsesEurusdInverse() {
        // EURUSD close = how many USD per 1 EUR.
        // 1 USD in EUR = 1 / EURUSD.close
        double eurusdClose = store.getAsOf("EURUSD", DATE).orElseThrow().close();
        double rate = fxService.getRate("USD", "EUR", DATE);
        assertThat(rate).isCloseTo(1.0 / eurusdClose, within(1e-9));
    }

    @Test
    void usdToJpyUsesUsdjpyDirect() {
        // USDJPY close = how many JPY per 1 USD.
        double usdjpyClose = store.getAsOf("USDJPY", DATE).orElseThrow().close();
        double rate = fxService.getRate("USD", "JPY", DATE);
        assertThat(rate).isCloseTo(usdjpyClose, within(1e-9));
    }

    @Test
    void eurToJpyCrossRateViaCurrencies() {
        // EUR → JPY cross: toUsd(EUR) * fromUsd(JPY)
        //   = EURUSD.close * USDJPY.close
        double eurusd = store.getAsOf("EURUSD", DATE).orElseThrow().close();
        double usdjpy = store.getAsOf("USDJPY", DATE).orElseThrow().close();
        double expected = eurusd * usdjpy;

        double rate = fxService.getRate("EUR", "JPY", DATE);
        assertThat(rate).isCloseTo(expected, within(1e-6));
    }

    @Test
    void gbpToChfCrossRate() {
        // GBP → CHF: toUsd(GBP) * fromUsd(CHF)
        //   GBPUSD: base=GBP, quote=USD  →  1 GBP = close USD  →  toUsd(GBP) = GBPUSD.close
        //   USDCHF: base=USD, quote=CHF  →  1 USD = close CHF  →  fromUsd(CHF) = USDCHF.close
        double gbpusd = store.getAsOf("GBPUSD", DATE).orElseThrow().close();
        double usdchf = store.getAsOf("USDCHF", DATE).orElseThrow().close();
        double expected = gbpusd * usdchf;

        double rate = fxService.getRate("GBP", "CHF", DATE);
        assertThat(rate).isCloseTo(expected, within(1e-6));
    }

    @Test
    void convertPreservesIdentity() {
        // Converting to the same currency must be a no-op.
        double price = 185.50;
        assertThat(fxService.convert(price, "USD", "USD", DATE)).isEqualTo(price);
    }

    @Test
    void convertAndBackIsApproximatelyIdentity() {
        // USD → EUR → USD should recover the original price (up to floating point).
        double price = 185.50;
        double inEur = fxService.convert(price, "USD", "EUR", DATE);
        double backToUsd = fxService.convert(inEur, "EUR", "USD", DATE);
        assertThat(backToUsd).isCloseTo(price, within(1e-6));
    }

    @Test
    void unknownCurrencyThrows() {
        assertThatThrownBy(() -> fxService.getRate("USD", "XYZ", DATE))
                .isInstanceOf(UnknownCurrencyException.class);
    }

    @Test
    void fxRateOnWeekendUsesLastTradingDay() {
        // FX markets trade Monday–Friday. Saturday should fall back to Friday's rate.
        LocalDate saturday = LocalDate.of(2024, 6, 8);
        LocalDate friday = LocalDate.of(2024, 6, 7);

        double rateOnSaturday = fxService.getRate("USD", "EUR", saturday);
        double rateOnFriday = fxService.getRate("USD", "EUR", friday);

        // Both should use Friday's data, so rates must be equal.
        assertThat(rateOnSaturday).isEqualTo(rateOnFriday);
    }
}
