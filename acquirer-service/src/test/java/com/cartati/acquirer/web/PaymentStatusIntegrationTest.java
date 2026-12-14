package com.cartati.acquirer.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.domain.Channel;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.acquirer.support.TestJwt;
import com.cartati.commons.transaction.TransactionStatus;

/** GET /api/acquirer/payments/{id} : jamais AUTORISEE par défaut ; décision relue dans le journal du switch. */
class PaymentStatusIntegrationTest extends SwitchStubIntegrationTest {

    @Autowired
    private PaymentRepository payments;

    private ResultActions readStatus(UUID id) throws Exception {
        return mvc.perform(get("/api/acquirer/payments/{id}", id).with(TestJwt.merchant(merchantUser)));
    }

    /** Paiement laissé EN_ATTENTE ISSUER_TIMEOUT par un switch en erreur ambiguë (500). */
    private UUID pendingAfterTimeout() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, problem(500, "INTERNAL_ERROR"));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250)).andExpect(jsonPath("$.status").value("EN_ATTENTE"));
        return id;
    }

    private static String view(UUID id, String fields) {
        return "{\"transactionId\":\"" + id + "\",\"issuerId\":\"BANK_C\",\"merchantId\":\"M-X\",\"channel\":\"POS\","
                + "\"amount\":1250,\"capturedAmount\":0,\"refundedAmount\":0,\"currency\":\"MAD\","
                + "\"maskedPan\":\"453210******0015\",\"reversalStatus\":\"NONE\",\"createdAt\":\"2026-12-12T10:00:00Z\","
                + "\"updatedAt\":\"2026-12-12T10:00:02Z\"," + fields + "}";
    }

    private static void journal(UUID id, String fields) {
        switchJournalAnswers(id, aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                .withBody(view(id, fields)));
    }

    @Test
    void a_decided_payment_is_returned_without_asking_the_switch() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, authorized(id));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250));

        readStatus(id).andExpect(status().isOk())
                .andExpect(header().string("X-Transaction-Id", id.toString()))
                .andExpect(jsonPath("$.status").value("AUTORISEE"))
                .andExpect(jsonPath("$.authorizationCode").value("A1B2C3"))
                .andExpect(jsonPath("$.capturedAmount").value(0))
                .andExpect(jsonPath("$.createdAt").exists())
                .andExpect(jsonPath("$.updatedAt").exists());
        SWITCH.verify(0, getRequestedFor(urlEqualTo("/api/switch/transactions/" + id)));
    }

    @Test
    void a_pending_payment_stays_pending_while_the_switch_knows_no_decision() throws Exception {
        UUID id = pendingAfterTimeout();
        journal(id, "\"status\":\"EN_ATTENTE\",\"pendingReason\":\"ISSUER_TIMEOUT\",\"reversalStatus\":\"PENDING\"");

        readStatus(id).andExpect(jsonPath("$.status").value("EN_ATTENTE"))
                .andExpect(jsonPath("$.pendingReason").value("ISSUER_TIMEOUT"))
                .andExpect(jsonPath("$.authorizationCode").doesNotExist());
        SWITCH.verify(1, getRequestedFor(urlEqualTo("/api/switch/transactions/" + id)));
    }

    @Test
    void a_silent_or_unaware_switch_never_makes_the_payment_authorized() throws Exception {
        UUID id = pendingAfterTimeout();
        // Journal muet (plus long que le budget de lecture du statut), puis transaction inconnue du switch
        switchJournalAnswers(id, aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                .withBody(view(id, "\"status\":\"AUTORISEE\",\"authorizationCode\":\"A1B2C3\"")).withFixedDelay(3000));
        readStatus(id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EN_ATTENTE"));

        switchJournalAnswers(id, problem(404, "TRANSACTION_INCONNUE"));
        readStatus(id).andExpect(jsonPath("$.status").value("EN_ATTENTE"));
        assertThat(payments.findById(id).orElseThrow().getStatus()).isEqualTo(TransactionStatus.EN_ATTENTE);
    }

    @Test
    void the_decision_found_in_the_switch_journal_is_applied_once() throws Exception {
        UUID id = pendingAfterTimeout();
        journal(id, "\"status\":\"AUTORISEE\",\"authorizationCode\":\"LATE01\"");

        readStatus(id).andExpect(jsonPath("$.status").value("AUTORISEE"))
                .andExpect(jsonPath("$.authorizationCode").value("LATE01"))
                .andExpect(jsonPath("$.pendingReason").doesNotExist());
        readStatus(id).andExpect(jsonPath("$.status").value("AUTORISEE"));

        SWITCH.verify(1, getRequestedFor(urlEqualTo("/api/switch/transactions/" + id)));
        assertThat(payments.findById(id).orElseThrow().getStatus()).isEqualTo(TransactionStatus.AUTORISEE);
    }

    @Test
    void a_refusal_found_in_the_switch_journal_is_applied() throws Exception {
        UUID id = pendingAfterTimeout();
        journal(id, "\"status\":\"REFUSEE\",\"refusalCode\":\"SOLDE_INSUFFISANT\"");

        readStatus(id).andExpect(jsonPath("$.status").value("REFUSEE"))
                .andExpect(jsonPath("$.refusalCode").value("SOLDE_INSUFFISANT"));
    }

    @Test
    void a_payment_waiting_for_its_otp_is_not_polled_at_the_switch() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, otpRequired(id, 3));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250, PaymentFixtures.VALID_PAN, Channel.ECOMMERCE));

        readStatus(id).andExpect(jsonPath("$.status").value("EN_ATTENTE"))
                .andExpect(jsonPath("$.pendingReason").value("OTP_REQUIRED"))
                .andExpect(jsonPath("$.otpAttemptsLeft").value(3));
        SWITCH.verify(0, getRequestedFor(urlEqualTo("/api/switch/transactions/" + id)));
    }

    @Test
    void access_is_limited_to_the_merchant_and_admins() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, authorized(id));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250));

        mvc.perform(get("/api/acquirer/payments/{id}", id).with(TestJwt.merchant(UUID.randomUUID())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_OPERATION"));
        mvc.perform(get("/api/acquirer/payments/{id}", id).with(TestJwt.user(UUID.randomUUID(), "CLIENT")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/acquirer/payments/{id}", id).with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTORISEE"));
        readStatus(UUID.randomUUID()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TRANSACTION_INCONNUE"));
    }
}
