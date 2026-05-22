package com.swimbird.fx.dto;

import java.time.LocalDate;
import java.util.List;

public record PriceRangeResponse(
        String instrument,
        LocalDate from,
        LocalDate to,
        String currency,
        List<PriceEntry> prices
) {}
