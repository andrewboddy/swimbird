package com.swimbird.fx.exception;

import java.time.LocalDate;

public class NoDataAvailableException extends RuntimeException {
    public NoDataAvailableException(String instrument, LocalDate date) {
        super("No price data available for " + instrument + " on or before " + date);
    }
}
