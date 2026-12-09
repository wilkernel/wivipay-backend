package com.wivipay.gateway.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wivipay.gateway.dto.PaymentRequest;
import com.wivipay.gateway.dto.PaymentResponse;
import com.wivipay.gateway.exception.PaymentProviderException;
import com.wivipay.gateway.model.PaymentTransaction.PaymentStatus;
import com.wivipay.gateway.provider.StripeProvider;
import com.wivipay.gateway.repository.PaymentTransactionRepository;
import com.wivipay.gateway.repository.TransactionLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Fluxo completo de pagamento contra um PostgreSQL real (Testcontainers).
 * O provedor Stripe é substituído por um mock: o teste não depende de rede
 * nem de chaves de API.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@SuppressWarnings("null")
class PaymentIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PaymentTransactionRepository repository;

    @Autowired
    private TransactionLogRepository transactionLogRepository;

    @MockBean
    private StripeProvider stripeProvider;

    private PaymentRequest request;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @BeforeEach
    void setUp() {
        transactionLogRepository.deleteAll();
        repository.deleteAll();

        request = new PaymentRequest();
        request.setAmount(BigDecimal.valueOf(100));
        request.setCurrency("BRL");
        request.setPaymentMethod("card_token");
        request.setProvider("stripe");

        when(stripeProvider.supports("stripe")).thenReturn(true);
        when(stripeProvider.getName()).thenReturn("stripe");
        when(stripeProvider.authorize(any())).thenReturn(providerResponse(PaymentStatus.AUTHORIZED));
        when(stripeProvider.capture("pi_123")).thenReturn(providerResponse(PaymentStatus.CAPTURED));
        when(stripeProvider.refund(eq("pi_123"), any())).thenReturn(providerResponse(PaymentStatus.REFUNDED));
    }

    private static PaymentResponse providerResponse(PaymentStatus status) {
        PaymentResponse response = new PaymentResponse();
        response.setProvider("stripe");
        response.setProviderTransactionId("pi_123");
        response.setAmount(BigDecimal.valueOf(100));
        response.setCurrency("BRL");
        response.setPaymentMethod("card_token");
        response.setStatus(status);
        return response;
    }

    @Test
    @WithMockUser(authorities = {"SCOPE_payments:write", "SCOPE_payments:read"})
    void shouldProcessPaymentFlowSuccessfully() throws Exception {
        String authorizeResponse = mockMvc.perform(post("/payments/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTHORIZED"))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String transactionId = objectMapper.readTree(authorizeResponse).get("id").asText();

        mockMvc.perform(post("/payments/capture/{id}", transactionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CAPTURED"));

        mockMvc.perform(post("/payments/refund/{id}", transactionId)
                .param("amount", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REFUNDED"));

        mockMvc.perform(get("/payments/{id}", transactionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REFUNDED"));
    }

    @Test
    void shouldReturnUnauthorizedWithoutToken() throws Exception {
        mockMvc.perform(post("/payments/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(authorities = "SCOPE_payments:read")
    void shouldReturnForbiddenWithoutWriteScope() throws Exception {
        mockMvc.perform(post("/payments/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(authorities = "SCOPE_payments:write")
    void shouldReturnBadRequestWithInvalidRequest() throws Exception {
        request.setAmount(BigDecimal.ZERO);

        mockMvc.perform(post("/payments/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.amount").exists());
    }

    @Test
    @WithMockUser(authorities = "SCOPE_payments:write")
    void shouldReturnBadGatewayWithoutLeakingProviderDetails() throws Exception {
        when(stripeProvider.authorize(any()))
                .thenThrow(new PaymentProviderException("Invalid API Key provided: sk_live_secret"));

        mockMvc.perform(post("/payments/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("sk_live"))));
    }

    @Test
    @WithMockUser(authorities = "SCOPE_payments:read")
    void shouldReturnNotFoundForUnknownPayment() throws Exception {
        mockMvc.perform(get("/payments/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(authorities = "SCOPE_payments:write")
    void shouldReturnNotFoundWhenCapturingUnknownPayment() throws Exception {
        mockMvc.perform(post("/payments/capture/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound());
        org.mockito.Mockito.verify(stripeProvider, org.mockito.Mockito.never()).capture(anyString());
    }
}
