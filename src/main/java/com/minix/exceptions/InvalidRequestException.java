package com.minix.exceptions;

/**
 * Thrown when a request outside order placing makes no sense: an alert price that is already
 * reached, following yourself, a bio that is too long...
 */
public class InvalidRequestException extends ExchangeException {
    public InvalidRequestException(String message) {
        super(message);
    }
}
