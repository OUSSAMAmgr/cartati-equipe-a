package com.cartati.acquirer.contract;

import static com.atlassian.oai.validator.mockmvc.OpenApiValidationMatchers.openApi;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.domain.Channel;
import com.cartati.acquirer.dto.PaymentRequest;
import com.cartati.acquirer.support.Contracts;
import com.cartati.acquirer.support.SwitchViews;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.acquirer.support.TestJwt;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;

/**
 * Tests de contrat de l'acquéreur, dans les deux sens :
 * <ul>
 *   <li>fournisseur : chaque requête et chaque réponse de l'API (statut, en-têtes, corps, ProblemDetail) est
 *       validée contre {@code acquirer.yaml} ;</li>
 *   <li>consommateur : chaque requête réellement envoyée au switch (simulé par WireMock) est validée contre
 *       {@code switch.yaml} (corps, {@code X-Transaction-Id}, {@code Idempotency-Key}).</li>
 * </ul>
 * Un champ renommé, un statut HTTP non documenté ou un en-tête oublié fait échouer la CI.
 */
class AcquirerContractTest extends SwitchStubIntegrationTest {

    private static final OpenApiInteractionValidator ACQUIRER = Contracts.validator("acquirer.yaml");
    private static final OpenApiInteractionValidator SWITCH_SPEC = Contracts.validator("switch.yaml");

    /** Corps tel qu'un client l'écrit : les champs absents ne sont pas envoyés ({@code wallet} n'est pas nullable). */
    @Override
    protected ResultActions pay(PaymentRequest request) throws Exception {
        return mvc.perform(post("/api/acquirer/payments").with(TestJwt.merchant(merchantUser))
                .header("Idempotency-Key", request.transactionId().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.copy().setSerializationInclusion(JsonInclude.Include.NON_NULL)
                        .writeValueAsString(request)));
    }

    /** Après chaque test : ce que l'acquéreur a envoyé au switch respecte le contrat du switch. */
    @AfterEach
    void requests_sent_to_the_switch_follow_its_contract() {
        for (ServeEvent event : SWITCH.getAllServeEvents()) {
            Contracts.assertValid("requête de A vers le switch " + event.getRequest().getUrl(),
                    SWITCH_SPEC.validateRequest(Contracts.toRequest(event.getRequest())));
        }
    }

    @Test
    void authorized_payment_and_its_status_follow_the_contract() throws Exception {
        UUID tx = UUID.randomUUID();
        switchAnswers(tx, authorized(tx));

        pay(PaymentFixtures.request(tx, merchant.getMerchantId(), 1250))
                .andExpect(status().isCreated())
                .andExpect(openApi().isValid(ACQUIRER));

        mvc.perform(get("/api/acquirer/payments/{id}", tx).with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isOk())
                .andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void duplicate_payment_replay_follows_the_contract() throws Exception {
        UUID tx = UUID.randomUUID();
        switchAnswers(tx, authorized(tx));
        pay(PaymentFixtures.request(tx, merchant.getMerchantId(), 1250)).andExpect(status().isCreated());

        pay(PaymentFixtures.request(tx, merchant.getMerchantId(), 1250))
                .andExpect(status().isCreated())
                .andExpect(openApi().isValid(ACQUIRER));
        pay(PaymentFixtures.request(tx, merchant.getMerchantId(), 9999))
                .andExpect(status().isConflict())
                .andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void refused_payment_follows_the_contract() throws Exception {
        UUID tx = UUID.randomUUID();
        switchAnswers(tx, refused(tx, "SOLDE_INSUFFISANT"));

        pay(PaymentFixtures.request(tx, merchant.getMerchantId(), 1250))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.refusalCode").value("SOLDE_INSUFFISANT"))
                .andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void otp_flow_follows_the_contract() throws Exception {
        UUID tx = UUID.randomUUID();
        switchAnswers(tx, otpRequired(tx, 3));
        pay(PaymentFixtures.request(tx, merchant.getMerchantId(), 1250, PaymentFixtures.VALID_PAN, Channel.ECOMMERCE))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pendingReason").value("OTP_REQUIRED"))
                .andExpect(openApi().isValid(ACQUIRER));

        switchAnswersOtp(tx, authorized(tx));
        submitOtp(tx, "123456")
                .andExpect(status().isOk())
                .andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void pending_payment_after_a_switch_failure_follows_the_contract() throws Exception {
        UUID tx = UUID.randomUUID();
        switchAnswers(tx, problem(500, "ERREUR_INTERNE"));

        pay(PaymentFixtures.request(tx, merchant.getMerchantId(), 1250))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.pendingReason").value("ISSUER_TIMEOUT"))
                .andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void business_errors_are_documented_problem_details() throws Exception {
        UUID tx = UUID.randomUUID();
        pay(PaymentFixtures.request(tx, merchant.getMerchantId(), 1250, PaymentFixtures.LUHN_INVALID_PAN, Channel.POS))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(openApi().isValid(ACQUIRER));

        mvc.perform(get("/api/acquirer/payments/{id}", UUID.randomUUID()).with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isNotFound())
                .andExpect(openApi().isValid(ACQUIRER));

        UUID unknownBin = UUID.randomUUID();
        SWITCH.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post("/api/switch/authorizations")
                .willReturn(problem(422, "BIN_INCONNU")));
        pay(PaymentFixtures.request(unknownBin, merchant.getMerchantId(), 1250, "4111111111111111", Channel.POS))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void capture_and_cancellation_follow_the_contract() throws Exception {
        UUID captured = authorizedPayment();
        capture(captured, 5000L).andExpect(status().isUnprocessableEntity()).andExpect(openApi().isValid(ACQUIRER));
        switchCaptures(SwitchViews.captured(captured, 1000, 0, "CAPTUREE"));
        capture(captured, 1000L).andExpect(status().isOk()).andExpect(openApi().isValid(ACQUIRER));
        capture(captured, 1000L).andExpect(status().isOk()).andExpect(openApi().isValid(ACQUIRER));
        capture(captured, null).andExpect(status().isConflict()).andExpect(openApi().isValid(ACQUIRER));
        cancel(captured).andExpect(status().isConflict()).andExpect(openApi().isValid(ACQUIRER));

        UUID cancelled = authorizedPayment();
        switchCancels(cancelled, SwitchViews.view(cancelled, "\"status\":\"ANNULEE\""));
        cancel(cancelled).andExpect(status().isOk()).andExpect(openApi().isValid(ACQUIRER));
        cancel(cancelled).andExpect(status().isOk()).andExpect(openApi().isValid(ACQUIRER));

        UUID unavailable = authorizedPayment();
        switchCancels(unavailable, problem(503, "BANQUE_INDISPONIBLE"));
        cancel(unavailable).andExpect(status().isServiceUnavailable()).andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void refunds_follow_the_contract() throws Exception {
        UUID tx = capturedPayment();
        UUID refundId = UUID.randomUUID();
        switchRefunds(refundId, refunded(refundId, tx, 250, 250, "CAPTUREE"));
        refund(tx, refundId, 250).andExpect(status().isCreated()).andExpect(openApi().isValid(ACQUIRER));
        refund(tx, refundId, 250).andExpect(status().isCreated()).andExpect(openApi().isValid(ACQUIRER));
        refund(tx, refundId, 300).andExpect(status().isConflict()).andExpect(openApi().isValid(ACQUIRER));
        refund(tx, UUID.randomUUID(), 1001).andExpect(status().isUnprocessableEntity())
                .andExpect(openApi().isValid(ACQUIRER));
        UUID unavailable = UUID.randomUUID();
        switchRefunds(unavailable, problem(503, "BANQUE_INDISPONIBLE"));
        refund(tx, unavailable, 100).andExpect(status().isServiceUnavailable()).andExpect(openApi().isValid(ACQUIRER));
        mvc.perform(get("/api/acquirer/payments/{id}/refunds", tx).with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isOk()).andExpect(openApi().isValid(ACQUIRER));
        mvc.perform(get("/api/acquirer/payments/{id}/refunds", tx).with(TestJwt.merchant(UUID.randomUUID())))
                .andExpect(status().isForbidden()).andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void daily_statement_follows_the_contract() throws Exception {
        capturedPayment();
        String day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString();
        mvc.perform(get("/api/acquirer/statements/daily").param("date", day).with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isOk()).andExpect(openApi().isValid(ACQUIRER));
        mvc.perform(get("/api/acquirer/statements/daily").param("date", day).with(TestJwt.merchant(merchantUser))
                        .header("Accept", "text/csv"))
                .andExpect(status().isOk()).andExpect(openApi().isValid(ACQUIRER));
        mvc.perform(get("/api/acquirer/statements/daily").param("date", day).with(TestJwt.admin()))
                .andExpect(status().isBadRequest()).andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void merchant_endpoints_follow_the_contract() throws Exception {
        UUID userId = UUID.randomUUID();
        mvc.perform(post("/api/acquirer/merchants").with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + userId + "\",\"name\":\"Épicerie Rif\",\"country\":\"MA\","
                                + "\"categoryCode\":\"5411\"}"))
                .andExpect(status().isCreated())
                .andExpect(openApi().isValid(ACQUIRER));

        mvc.perform(get("/api/acquirer/merchants/me").with(TestJwt.merchant(userId)))
                .andExpect(status().isOk())
                .andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void checkout_session_lifecycle_follows_the_contract() throws Exception {
        String created = mvc.perform(post("/api/acquirer/checkout/sessions")
                        .header("X-Merchant-Key", merchant.getPublishableKey())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":4990,\"orderReference\":\"CMD-1\"}"))
                .andExpect(status().isCreated())
                .andExpect(openApi().isValid(ACQUIRER))
                .andReturn().getResponse().getContentAsString();
        var node = json.readTree(created);
        UUID sessionId = UUID.fromString(node.get("sessionId").asText());
        UUID tx = UUID.fromString(node.get("transactionId").asText());
        String token = node.get("checkoutToken").asText();
        switchAnswers(tx, authorized(tx));

        mvc.perform(post("/api/acquirer/checkout/sessions/{id}/pay", sessionId).header("X-Checkout-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"card\":{\"pan\":\"" + PaymentFixtures.VALID_PAN
                                + "\",\"expiryMonth\":12,\"expiryYear\":2030,\"cvv\":\"123\"}}"))
                .andExpect(status().isCreated())
                .andExpect(openApi().isValid(ACQUIRER));
        mvc.perform(get("/api/acquirer/checkout/sessions/{id}", sessionId).header("X-Checkout-Token", token))
                .andExpect(status().isOk())
                .andExpect(openApi().isValid(ACQUIRER));
        mvc.perform(get("/api/acquirer/checkout/sessions/{id}", sessionId).header("X-Checkout-Token", "faux"))
                .andExpect(status().isUnauthorized())
                .andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void merchant_with_publishable_key_follows_the_contract() throws Exception {
        mvc.perform(get("/api/acquirer/merchants/me").with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isOk())
                .andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void payment_list_and_history_follow_the_contract() throws Exception {
        UUID tx = UUID.randomUUID();
        switchAnswers(tx, authorized(tx));
        pay(PaymentFixtures.request(tx, merchant.getMerchantId(), 1250)).andExpect(status().isCreated());

        mvc.perform(get("/api/acquirer/payments").param("status", "AUTORISEE").param("minAmount", "100")
                        .param("size", "5").with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isOk())
                .andExpect(openApi().isValid(ACQUIRER));
        mvc.perform(get("/api/acquirer/payments/{id}", tx).with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isOk())
                .andExpect(openApi().isValid(ACQUIRER));
    }

    @Test
    void wallet_payment_follows_both_contracts() throws Exception {
        UUID tx = UUID.randomUUID();
        switchAnswers(tx, authorized(tx));
        mvc.perform(post("/api/acquirer/payments").with(TestJwt.merchant(merchantUser))
                        .header("Idempotency-Key", tx.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"transactionId\":\"" + tx + "\",\"merchantId\":\"" + merchant.getMerchantId()
                                + "\",\"amount\":1250,\"channel\":\"WALLET\",\"wallet\":{\"token\":\"4000123412341234\","
                                + "\"cryptogram\":\"AbCdEfGhIjKlMnOpQrStUv\",\"atc\":3}}"))
                .andExpect(status().isCreated())
                .andExpect(openApi().isValid(ACQUIRER));
    }
}
