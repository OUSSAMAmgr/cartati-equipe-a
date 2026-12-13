package com.cartati.acquirer.web;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.acquirer.support.TestJwt;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Boutique publique (CFL-80) : session ouverte avec la clé publiable (sans JWT), payée avec le seul jeton de
 * session ; montant et commerçant figés ; double clic idempotent ; jeton faux, session expirée.
 */
class CheckoutIntegrationTest extends SwitchStubIntegrationTest {

    private static final String CARD = "{\"card\":{\"pan\":\"" + PaymentFixtures.VALID_PAN
            + "\",\"expiryMonth\":12,\"expiryYear\":2030,\"cvv\":\"123\"}}";
    private static final String OTHER_CARD = "{\"card\":{\"pan\":\"5555555555554444\","
            + "\"expiryMonth\":12,\"expiryYear\":2030,\"cvv\":\"123\"}}";

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private JdbcTemplate jdbc;

    private record Session(UUID id, UUID transactionId, String token) {
    }

    private Session openSession(long amount) throws Exception {
        String body = mvc.perform(post("/api/acquirer/checkout/sessions")
                        .header("X-Merchant-Key", merchant.getPublishableKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":" + amount + ",\"orderReference\":\"CMD-42\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.merchantId").value(merchant.getMerchantId()))
                .andExpect(jsonPath("$.merchantName").value("Boutique Atlas"))
                .andExpect(jsonPath("$.amount").value(amount))
                .andExpect(jsonPath("$.currency").value("MAD"))
                .andExpect(jsonPath("$.checkoutToken").isNotEmpty())
                .andExpect(jsonPath("$.payment").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = json.readTree(body);
        return new Session(UUID.fromString(node.get("sessionId").asText()),
                UUID.fromString(node.get("transactionId").asText()), node.get("checkoutToken").asText());
    }

    private ResultActions paySession(Session session, String token, String card) throws Exception {
        var request = post("/api/acquirer/checkout/sessions/{id}/pay", session.id())
                .contentType(MediaType.APPLICATION_JSON).content(card);
        if (token != null) {
            request.header("X-Checkout-Token", token);
        }
        return mvc.perform(request);
    }

    @Test
    void session_opened_with_the_publishable_key_is_paid_with_the_session_token_only() throws Exception {
        Session session = openSession(4990);
        switchAnswers(session.transactionId(), authorized(session.transactionId()));

        paySession(session, session.token(), CARD)
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Transaction-Id", session.transactionId().toString()))
                .andExpect(jsonPath("$.status").value("AUTORISEE"))
                .andExpect(jsonPath("$.amount").value(4990))
                .andExpect(jsonPath("$.channel").value("ECOMMERCE"))
                .andExpect(jsonPath("$.orderReference").value("CMD-42"));

        // Montant et commerçant viennent de la session, pas du navigateur
        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/authorizations"))
                .withRequestBody(matchingJsonPath("$.transactionId", equalTo(session.transactionId().toString())))
                .withRequestBody(matchingJsonPath("$.amount", equalTo("4990")))
                .withRequestBody(matchingJsonPath("$.merchantId", equalTo(merchant.getMerchantId()))));

        mvc.perform(get("/api/acquirer/checkout/sessions/{id}", session.id())
                        .header("X-Checkout-Token", session.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checkoutToken").doesNotExist())
                .andExpect(jsonPath("$.payment.status").value("AUTORISEE"));
    }

    @Test
    void double_click_replays_the_same_payment_and_another_card_is_a_conflict() throws Exception {
        Session session = openSession(1250);
        switchAnswers(session.transactionId(), authorized(session.transactionId()));

        String first = paySession(session, session.token(), CARD).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = paySession(session, session.token(), CARD).andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(second).isEqualTo(first);
        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/authorizations")));
        paySession(session, session.token(), OTHER_CARD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertThat(payments.findById(session.transactionId())).isPresent();
    }

    @Test
    void ecommerce_otp_goes_through_the_session() throws Exception {
        Session session = openSession(1250);
        switchAnswers(session.transactionId(), otpRequired(session.transactionId(), 3));
        switchAnswersOtp(session.transactionId(), authorized(session.transactionId()));

        paySession(session, session.token(), CARD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pendingReason").value("OTP_REQUIRED"));
        mvc.perform(post("/api/acquirer/checkout/sessions/{id}/otp", session.id())
                        .header("X-Checkout-Token", session.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"otp\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTORISEE"));
    }

    @Test
    void wrong_or_missing_token_is_401_and_never_reaches_the_switch() throws Exception {
        Session session = openSession(1250);

        paySession(session, "faux-jeton", CARD).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("JETON_SESSION_INVALIDE"));
        paySession(session, null, CARD).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/acquirer/checkout/sessions/{id}", session.id()))
                .andExpect(status().isUnauthorized());
        SWITCH.verify(0, postRequestedFor(urlEqualTo("/api/switch/authorizations")));
        assertThat(payments.findById(session.transactionId())).isEmpty();
    }

    @Test
    void unknown_publishable_key_or_no_credentials_cannot_open_a_session() throws Exception {
        mvc.perform(post("/api/acquirer/checkout/sessions").header("X-Merchant-Key", "pk_inconnue")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":100}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("CLE_MARCHAND_INVALIDE"));
        mvc.perform(post("/api/acquirer/checkout/sessions")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":100}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/acquirer/checkout/sessions").header("X-Merchant-Key", merchant.getPublishableKey())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":12.5}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void merchant_jwt_can_open_a_session_too() throws Exception {
        mvc.perform(post("/api/acquirer/checkout/sessions").with(TestJwt.merchant(merchantUser))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":700}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.merchantId").value(merchant.getMerchantId()));
    }

    @Test
    void expired_session_cannot_be_paid() throws Exception {
        Session session = openSession(1250);
        jdbc.update("UPDATE checkout_sessions SET expires_at = ? WHERE session_id = ?",
                java.sql.Timestamp.from(Instant.now().minus(Duration.ofMinutes(1))), session.id());

        paySession(session, session.token(), CARD)
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("SESSION_EXPIREE"));
        SWITCH.verify(0, postRequestedFor(urlEqualTo("/api/switch/authorizations")));
    }

    @Test
    void the_token_is_stored_only_as_a_hash() throws Exception {
        Session session = openSession(1250);
        String stored = jdbc.queryForObject("SELECT token_hash FROM checkout_sessions WHERE session_id = ?",
                String.class, session.id());
        assertThat(stored).hasSize(64).isNotEqualTo(session.token()).doesNotContain(session.token());
    }

    @Test
    void merchant_sees_its_publishable_key() throws Exception {
        mvc.perform(get("/api/acquirer/merchants/me").with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishableKey").value(merchant.getPublishableKey()));
    }
}
