package com.wivipay.gateway.exception;

/** Falha ao se comunicar com o provedor de pagamento (HTTP 502). */
public class PaymentProviderException extends RuntimeException {

    public PaymentProviderException(String message) {
        super(message);
    }

    public PaymentProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
