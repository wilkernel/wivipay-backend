package com.wivipay.gateway.exception;

/** A mesma Idempotency-Key foi reutilizada com um corpo diferente (HTTP 422). */
public class IdempotencyConflictException extends RuntimeException {

    public IdempotencyConflictException(String message) {
        super(message);
    }
}
