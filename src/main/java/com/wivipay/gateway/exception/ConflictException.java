package com.wivipay.gateway.exception;

/** Conflito com um recurso existente, como e-mail ou documento duplicado (HTTP 409). */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }

    public ConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
