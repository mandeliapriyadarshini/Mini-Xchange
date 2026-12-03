package com.minix.exceptions;

/** Thrown when something asked for does not exist, e.g. a profile for an unknown username. */
public class NotFoundException extends ExchangeException {
    public NotFoundException(String message) {
        super(message);
    }
}
