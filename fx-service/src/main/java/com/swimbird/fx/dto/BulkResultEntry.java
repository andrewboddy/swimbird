package com.swimbird.fx.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDate;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record BulkResultEntry(
        String instrument,
        LocalDate requestedDate,
        LocalDate effectiveDate,
        Double close,
        String currency,
        String error
) {}
