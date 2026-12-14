package com.cartati.acquirer;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cartati.acquirer.domain.Merchant;
import com.cartati.acquirer.dto.PaymentRequest;
import com.cartati.acquirer.repository.MerchantRepository;
import com.cartati.acquirer.support.TestJwt;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;

/**
 * Tests avec un switch simulé (WireMock : réponses, lenteur, pannes choisies par test). Un commerçant neuf par
 * test, lié à un utilisateur MERCHANT ; circuit remis à zéro avant chaque test.
 */
public abstract class SwitchStubIntegrationTest extends PostgresIntegrationTest {

    protected static final WireMockServer SWITCH = new WireMockServer(options().dynamicPort());

    static {
        SWITCH.start();
    }

    @DynamicPropertySource
    static void switchUrl(DynamicPropertyRegistry registry) {
        registry.add("cartati.acquirer.switch-url", SWITCH::baseUrl);
    }

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected ObjectMapper json;

    @Autowired
    protected CircuitBreakerRegistry circuitBreakers;

    @Autowired
    private MerchantRepository merchants;

    protected UUID merchantUser;
    protected Merchant merchant;

    @BeforeEach
    protected void resetSwitchAndMerchant() {
        SWITCH.resetAll();
        circuitBreakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
        merchantUser = UUID.randomUUID();
        merchant = merchants.save(Merchant.create(merchantUser, "Boutique Atlas", "MA", "5411", null, Instant.now()));
    }

    protected ResultActions pay(PaymentRequest request) throws Exception {
        return mvc.perform(post("/api/acquirer/payments").with(TestJwt.merchant(merchantUser))
                .header("Idempotency-Key", request.transactionId().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(request)));
    }

    protected ResultActions submitOtp(UUID transactionId, String otp) throws Exception {
        return mvc.perform(post("/api/acquirer/payments/{id}/otp", transactionId).with(TestJwt.merchant(merchantUser))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"otp\":\"" + otp + "\"}"));
    }

    /** Paiement POS de 1250 centimes AUTORISEE par le switch simulé. */
    protected UUID authorizedPayment() throws Exception {
        UUID transactionId = UUID.randomUUID();
        switchAnswers(transactionId, authorized(transactionId));
        pay(com.cartati.acquirer.support.PaymentFixtures.request(transactionId, merchant.getMerchantId(), 1250));
        return transactionId;
    }

    protected ResultActions capture(UUID transactionId, Long amount) throws Exception {
        var request = post("/api/acquirer/payments/{id}/capture", transactionId).with(TestJwt.merchant(merchantUser));
        if (amount != null) {
            request.contentType(MediaType.APPLICATION_JSON).content("{\"amount\":" + amount + "}");
        }
        return mvc.perform(request);
    }

    protected ResultActions cancel(UUID transactionId) throws Exception {
        return mvc.perform(post("/api/acquirer/payments/{id}/cancel", transactionId).with(TestJwt.merchant(merchantUser)));
    }

    /** Paiement de 1250 centimes autorisé puis capturé en totalité. */
    protected UUID capturedPayment() throws Exception {
        UUID transactionId = authorizedPayment();
        switchCaptures(com.cartati.acquirer.support.SwitchViews.captured(transactionId, 1250, 0, "CAPTUREE"));
        capture(transactionId, null);
        SWITCH.resetRequests();
        return transactionId;
    }

    protected ResultActions refund(UUID transactionId, UUID refundId, long amount) throws Exception {
        return mvc.perform(post("/api/acquirer/payments/{id}/refunds", transactionId).with(TestJwt.merchant(merchantUser))
                .header("Idempotency-Key", refundId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"refundId\":\"" + refundId + "\",\"amount\":" + amount + ",\"reason\":\"Article retourné\"}"));
    }

    protected static void switchRefunds(UUID refundId, ResponseDefinitionBuilder response) {
        SWITCH.stubFor(WireMock.post(urlEqualTo("/api/switch/refunds"))
                .withRequestBody(matchingJsonPath("$.refundId", equalTo(refundId.toString())))
                .willReturn(response));
    }

    protected static ResponseDefinitionBuilder refunded(UUID refundId, UUID transactionId, long amount, long total,
                                                        String status) {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                .withBody("{\"refundId\":\"" + refundId + "\",\"transactionId\":\"" + transactionId + "\",\"amount\":"
                        + amount + ",\"refundedTotal\":" + total + ",\"status\":\"" + status
                        + "\",\"refundedAt\":\"2026-12-12T12:00:00Z\"}");
    }

    protected static void switchCaptures(ResponseDefinitionBuilder response) {
        SWITCH.stubFor(WireMock.post(urlEqualTo("/api/switch/captures")).willReturn(response));
    }

    protected static void switchCancels(UUID transactionId, ResponseDefinitionBuilder response) {
        SWITCH.stubFor(WireMock.post(urlEqualTo("/api/switch/authorizations/" + transactionId + "/cancel"))
                .willReturn(response));
    }

    /** Réponse d'autorisation du switch pour ce transactionId. */
    protected static void switchAnswers(UUID transactionId, ResponseDefinitionBuilder response) {
        SWITCH.stubFor(WireMock.post(urlEqualTo("/api/switch/authorizations"))
                .withRequestBody(matchingJsonPath("$.transactionId", equalTo(transactionId.toString())))
                .willReturn(response));
    }

    protected static void switchAnswersOtp(UUID transactionId, ResponseDefinitionBuilder response) {
        SWITCH.stubFor(WireMock.post(urlEqualTo("/api/switch/authorizations/" + transactionId + "/otp"))
                .willReturn(response));
    }

    protected static void switchJournalAnswers(UUID transactionId, ResponseDefinitionBuilder response) {
        SWITCH.stubFor(WireMock.get(urlEqualTo("/api/switch/transactions/" + transactionId)).willReturn(response));
    }

    protected static ResponseDefinitionBuilder decision(UUID transactionId, String fields) {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                .withBody("{\"transactionId\":\"" + transactionId + "\",\"amount\":1250,\"issuerId\":\"BANK_C\","
                        + "\"maskedPan\":\"453210******0015\",\"respondedAt\":\"2026-12-12T10:00:01Z\"," + fields + "}");
    }

    protected static ResponseDefinitionBuilder authorized(UUID transactionId) {
        return decision(transactionId, "\"status\":\"AUTORISEE\",\"authorizationCode\":\"A1B2C3\"");
    }

    protected static ResponseDefinitionBuilder refused(UUID transactionId, String code) {
        return decision(transactionId, "\"status\":\"REFUSEE\",\"refusalCode\":\"" + code + "\"");
    }

    protected static ResponseDefinitionBuilder otpRequired(UUID transactionId, int attemptsLeft) {
        return decision(transactionId, "\"status\":\"EN_ATTENTE\",\"pendingReason\":\"OTP_REQUIRED\","
                + "\"otpExpiresAt\":\"2026-12-12T10:05:00Z\",\"otpAttemptsLeft\":" + attemptsLeft);
    }

    protected static ResponseDefinitionBuilder problem(int status, String code) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/problem+json")
                .withBody("{\"status\":" + status + ",\"code\":\"" + code + "\"}");
    }
}
