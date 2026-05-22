package com.swimbird.fx.exception;

public class InstrumentNotFoundException extends RuntimeException {
    public InstrumentNotFoundException(String symbol) {
        super("Unknown instrument: " + symbol);
    }
}
