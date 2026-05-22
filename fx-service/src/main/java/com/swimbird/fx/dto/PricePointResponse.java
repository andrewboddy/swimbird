package com.swimbird.fx.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDate;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PricePointResponse(
        String instrument,
        LocalDate requestedDate,
        LocalDate effectiveDate,
        double close,
        String currency,
        String sourceCurrency,
        Double fxRate
) {}
