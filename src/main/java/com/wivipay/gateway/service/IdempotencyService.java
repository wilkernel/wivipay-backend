package com.wivipay.gateway.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wivipay.gateway.exception.BusinessRuleException;
import com.wivipay.gateway.exception.ConflictException;
import com.wivipay.gateway.exception.IdempotencyConflictException;
import com.wivipay.gateway.model.IdempotencyRecord;
import com.wivipay.gateway.model.IdempotencyRecord.Status;
import com.wivipay.gateway.repository.IdempotencyRecordRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Garante que uma operação feita com a mesma {@code Idempotency-Key} seja
 * executada uma única vez.
 *
 * Fluxo:
 * <ol>
 *   <li>Se a chave já foi concluída com o mesmo corpo, devolve a resposta guardada.</li>
 *   <li>Se foi usada com outro corpo, recusa com 422.</li>
 *   <li>Se ainda está em processamento (requisição concorrente), recusa com 409.</li>
 *   <li>Caso contrário, reserva a chave numa transação própria, executa a
 *       operação e grava a resposta. Se a operação falhar, libera a chave para
 *       que o cliente possa tentar de novo.</li>
 * </ol>
 *
 * A reserva usa {@code REQUIRES_NEW} e a restrição única (principal, chave) do
 * banco: duas requisições simultâneas com a mesma chave não conseguem ambas
 * reservar, então o provedor nunca é chamado duas vezes.
 */
@Slf4j
@Service
public class IdempotencyService {

    private static final Pattern VALID_KEY = Pattern.compile("^[A-Za-z0-9_\\-:.]{8,255}$");

    private final IdempotencyRecordRepository repository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate newTransaction;
    private final Duration retention;
    private final Clock clock;

    public IdempotencyService(IdempotencyRecordRepository repository,
                              ObjectMapper objectMapper,
                              PlatformTransactionManager transactionManager,
                              @Value("${wivipay.idempotency.retention:PT24H}") Duration retention,
                              Optional<Clock> clock) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.retention = retention;
        this.clock = clock.orElse(Clock.systemUTC());
    }

    public record Result<T>(T body, boolean replayed) {
    }

    public <T> Result<T> execute(String principal, String key, Object request,
                                 Class<T> responseType, Supplier<T> operation) {
        validateKey(key);
        String hash = hash(request);

        Optional<IdempotencyRecord> existing = repository.findByPrincipalAndIdempotencyKey(principal, key);
        if (existing.isPresent()) {
            IdempotencyRecord record = existing.get();
            if (isExpired(record)) {
                newTransaction.executeWithoutResult(status -> repository.deleteById(record.getId()));
            } else {
                return replayOrReject(record, hash, responseType);
            }
        }

        IdempotencyRecord reserved = reserve(principal, key, hash);

        T response;
        try {
            response = operation.get();
        } catch (RuntimeException ex) {
            newTransaction.executeWithoutResult(status -> repository.deleteById(reserved.getId()));
            throw ex;
        }

        complete(reserved, response);
        return new Result<>(response, false);
    }

    private <T> Result<T> replayOrReject(IdempotencyRecord record, String hash, Class<T> responseType) {
        if (!record.getRequestHash().equals(hash)) {
            throw new IdempotencyConflictException(
                    "Esta Idempotency-Key já foi usada com um corpo de requisição diferente.");
        }
        if (record.getStatus() == Status.IN_PROGRESS) {
            throw new ConflictException("Uma requisição com esta Idempotency-Key ainda está em processamento.");
        }
        try {
            log.info("Repetindo resposta idempotente para a chave {}", record.getIdempotencyKey());
            return new Result<>(objectMapper.readValue(record.getResponseBody(), responseType), true);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Resposta idempotente armazenada é inválida", e);
        }
    }

    private IdempotencyRecord reserve(String principal, String key, String hash) {
        try {
            return newTransaction.execute(status -> {
                IdempotencyRecord record = new IdempotencyRecord();
                record.setPrincipal(principal);
                record.setIdempotencyKey(key);
                record.setRequestHash(hash);
                record.setStatus(Status.IN_PROGRESS);
                record.setCreatedAt(Instant.now(clock));
                return repository.saveAndFlush(record);
            });
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Uma requisição com esta Idempotency-Key ainda está em processamento.");
        }
    }

    private void complete(IdempotencyRecord reserved, Object response) {
        String body;
        try {
            body = objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Não foi possível serializar a resposta", e);
        }
        newTransaction.executeWithoutResult(status -> {
            reserved.setStatus(Status.COMPLETED);
            reserved.setResponseBody(body);
            repository.save(reserved);
        });
    }

    private boolean isExpired(IdempotencyRecord record) {
        return record.getCreatedAt().plus(retention).isBefore(Instant.now(clock));
    }

    private static void validateKey(String key) {
        if (key == null || !VALID_KEY.matcher(key).matches()) {
            throw new BusinessRuleException(
                    "Idempotency-Key deve ter de 8 a 255 caracteres (letras, números, '-', '_', ':' ou '.').");
        }
    }

    private String hash(Object request) {
        try {
            byte[] body = objectMapper.writeValueAsString(request).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Não foi possível calcular o hash da requisição", e);
        }
    }
}
