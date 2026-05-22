package com.swimbird.fx.exception;

public class UnknownCurrencyException extends RuntimeException {
    public UnknownCurrencyException(String ccy) {
        super("No FX pair available for currency: " + ccy);
    }
}
