package com.wivipay.gateway.model;

import jakarta.persistence.*;
import lombok.Data;

import java.time.Instant;
import java.util.UUID;

/**
 * Registro de uma requisição feita com o cabeçalho {@code Idempotency-Key}.
 *
 * A chave é única por cliente (subject do JWT). Guardamos o hash do corpo para
 * detectar reutilização da chave com outro conteúdo e a resposta já serializada
 * para devolver exatamente o mesmo resultado em uma repetição.
 */
@Data
@Entity
@Table(name = "idempotency_keys",
        uniqueConstraints = @UniqueConstraint(name = "uk_idempotency_principal_key",
                columnNames = {"principal", "idempotency_key"}))
public class IdempotencyRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 255)
    private String principal;

    @Column(name = "idempotency_key", nullable = false, length = 255)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "response_body", columnDefinition = "TEXT")
    private String responseBody;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public enum Status {
        IN_PROGRESS,
        COMPLETED
    }
}
