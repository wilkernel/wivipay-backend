package com.wivipay.gateway.controller;

import com.wivipay.gateway.dto.PaymentRequest;
import com.wivipay.gateway.dto.PaymentResponse;
import com.wivipay.gateway.service.IdempotencyService;
import com.wivipay.gateway.service.PaymentService;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.UUID;

@RestController
@RequestMapping("/payments")
@RequiredArgsConstructor
@Tag(name = "Pagamentos", description = "API de Pagamentos")
public class PaymentController {

    static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final PaymentService paymentService;
    private final IdempotencyService idempotencyService;

    @Operation(summary = "Autorizar pagamento", description = "Autoriza um pagamento através do provedor especificado")
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "Pagamento autorizado com sucesso"),
        @ApiResponse(responseCode = "400", description = "Requisição inválida"),
        @ApiResponse(responseCode = "401", description = "Não autorizado"),
        @ApiResponse(responseCode = "409", description = "Requisição com a mesma Idempotency-Key em processamento"),
        @ApiResponse(responseCode = "422", description = "Idempotency-Key reutilizada com outro corpo"),
        @ApiResponse(responseCode = "502", description = "Falha no provedor de pagamento"),
        @ApiResponse(responseCode = "500", description = "Erro interno do servidor")
    })
    @PostMapping("/authorize")
    @PreAuthorize("hasAuthority('SCOPE_payments:write')")
    public ResponseEntity<PaymentResponse> authorize(
            @Valid @RequestBody PaymentRequest request,
            @Parameter(description = "Chave única por tentativa de pagamento. Repetir a mesma chave com o mesmo "
                    + "corpo devolve o resultado original sem cobrar de novo.", example = "pedido-123-tentativa-1")
            @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
            Authentication authentication) {
        if (idempotencyKey == null) {
            return ResponseEntity.ok(paymentService.authorize(request));
        }

        IdempotencyService.Result<PaymentResponse> result = idempotencyService.execute(
                authentication.getName(), idempotencyKey, request, PaymentResponse.class,
                () -> paymentService.authorize(request));

        return ResponseEntity.ok()
                .header(IDEMPOTENCY_HEADER, idempotencyKey)
                .header(REPLAYED_HEADER, String.valueOf(result.replayed()))
                .body(result.body());
    }

    @Operation(summary = "Capturar pagamento", description = "Captura um pagamento previamente autorizado")
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "Pagamento capturado com sucesso"),
        @ApiResponse(responseCode = "400", description = "Requisição inválida"),
        @ApiResponse(responseCode = "401", description = "Não autorizado"),
        @ApiResponse(responseCode = "404", description = "Transação não encontrada"),
        @ApiResponse(responseCode = "500", description = "Erro interno do servidor")
    })
    @PostMapping("/capture/{transactionId}")
    @PreAuthorize("hasAuthority('SCOPE_payments:write')")
    public ResponseEntity<PaymentResponse> capture(@PathVariable UUID transactionId) {
        return ResponseEntity.ok(paymentService.capture(transactionId));
    }

    @Operation(summary = "Estornar pagamento", description = "Estorna um pagamento previamente capturado")
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "Pagamento estornado com sucesso"),
        @ApiResponse(responseCode = "400", description = "Requisição inválida"),
        @ApiResponse(responseCode = "401", description = "Não autorizado"),
        @ApiResponse(responseCode = "404", description = "Transação não encontrada"),
        @ApiResponse(responseCode = "500", description = "Erro interno do servidor")
    })
    @PostMapping("/refund/{transactionId}")
    @PreAuthorize("hasAuthority('SCOPE_payments:write')")
    public ResponseEntity<PaymentResponse> refund(
            @PathVariable UUID transactionId,
            @RequestParam BigDecimal amount) {
        return ResponseEntity.ok(paymentService.refund(transactionId, amount));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_payments:read')")
    @Operation(summary = "Consultar pagamento", description = "Consulta o status de um pagamento")
    @ApiResponse(responseCode = "200", description = "Pagamento encontrado")
    @ApiResponse(responseCode = "404", description = "Transação não encontrada")
    @ApiResponse(responseCode = "401", description = "Não autorizado")
    public ResponseEntity<PaymentResponse> getPayment(@PathVariable UUID id) {
        PaymentResponse payment = paymentService.getPayment(id);
        return ResponseEntity.ok(payment);
    }
} 