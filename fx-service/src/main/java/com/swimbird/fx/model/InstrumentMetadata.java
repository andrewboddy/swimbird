package com.swimbird.fx.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDate;

public record InstrumentMetadata(
        String symbol,
        String type,
        @JsonProperty("quote_ccy") String quoteCcy,
        @JsonProperty("base_ccy") String baseCcy,
        @JsonProperty("source_ticker") String sourceTicker,
        int rows,
        @JsonProperty("first_date") LocalDate firstDate,
        @JsonProperty("last_date") LocalDate lastDate
) {}
