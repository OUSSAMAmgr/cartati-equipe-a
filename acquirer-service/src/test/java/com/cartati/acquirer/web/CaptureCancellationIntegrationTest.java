package com.cartati.acquirer.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.support.SwitchViews;
import com.cartati.acquirer.support.TestJwt;
import com.cartati.commons.transaction.TransactionStatus;
import com.github.tomakehurst.wiremock.http.Fault;

/** Capture et annulation d'un paiement autorisé par son commerçant, relayées au switch. */
class CaptureCancellationIntegrationTest extends SwitchStubIntegrationTest {

    @Autowired
    private PaymentRepository payments;

    private TransactionStatus statusOf(UUID transactionId) {
        return payments.findById(transactionId).orElseThrow().getStatus();
    }

    @Test
    void a_full_capture_by_default_is_relayed_and_recorded() throws Exception {
        UUID id = authorizedPayment();
        switchCaptures(SwitchViews.captured(id, 1250, 0, "CAPTUREE"));

        capture(id, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CAPTUREE"))
                .andExpect(jsonPath("$.capturedAmount").value(1250))
                .andExpect(jsonPath("$.refundedAmount").value(0));

        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/captures"))
                .withHeader("X-Transaction-Id", equalTo(id.toString()))
                .withHeader("Idempotency-Key", equalTo(id.toString()))
                .withRequestBody(equalToJson("{\"transactionId\":\"" + id + "\",\"amount\":1250}")));
        assertThat(statusOf(id)).isEqualTo(TransactionStatus.CAPTUREE);
    }

    @Test
    void a_partial_capture_is_idempotent_and_another_amount_is_a_conflict() throws Exception {
        UUID id = authorizedPayment();
        switchCaptures(SwitchViews.captured(id, 1000, 0, "CAPTUREE"));
        capture(id, 1000L).andExpect(status().isOk()).andExpect(jsonPath("$.capturedAmount").value(1000));

        capture(id, 1000L).andExpect(status().isOk()).andExpect(jsonPath("$.capturedAmount").value(1000));
        capture(id, 1250L).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/captures")));
    }

    @Test
    void a_capture_is_checked_before_calling_the_switch() throws Exception {
        UUID id = authorizedPayment();
        capture(id, 1251L).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MONTANT_SUPERIEUR_AUTORISE"));
        capture(id, 0L).andExpect(status().isBadRequest());

        UUID refused = UUID.randomUUID();
        switchAnswers(refused, refused(refused, "SOLDE_INSUFFISANT"));
        pay(com.cartati.acquirer.support.PaymentFixtures.request(refused, merchant.getMerchantId(), 1250));
        capture(refused, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSITION_INTERDITE"));
        cancel(refused).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSITION_INTERDITE"));

        SWITCH.verify(0, postRequestedFor(urlEqualTo("/api/switch/captures")));
        SWITCH.verify(0, postRequestedFor(urlMatching("/api/switch/authorizations/.*/cancel")));
    }

    @Test
    void a_refusal_of_the_bank_is_relayed_and_an_outage_is_a_503_leaving_the_payment_authorized() throws Exception {
        UUID id = authorizedPayment();
        switchCaptures(problem(409, "TRANSITION_INTERDITE"));
        capture(id, null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TRANSITION_INTERDITE"));

        switchCaptures(problem(503, "BANQUE_INDISPONIBLE"));
        capture(id, null).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BANQUE_INDISPONIBLE"));
        switchCaptures(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));
        capture(id, null).andExpect(status().isServiceUnavailable());
        assertThat(statusOf(id)).isEqualTo(TransactionStatus.AUTORISEE);

        // Profil de test : fenêtre de 4 appels, les deux pannes ont ouvert le circuit ; la banque revient
        circuitBreakers.getAllCircuitBreakers().forEach(io.github.resilience4j.circuitbreaker.CircuitBreaker::reset);
        switchCaptures(SwitchViews.captured(id, 1250, 0, "CAPTUREE"));
        capture(id, null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CAPTUREE"));
    }

    @Test
    void a_cancel_is_relayed_once_then_replayed() throws Exception {
        UUID id = authorizedPayment();
        switchCancels(id, SwitchViews.view(id, "\"status\":\"ANNULEE\""));

        cancel(id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ANNULEE"));
        cancel(id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ANNULEE"));

        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/authorizations/" + id + "/cancel"))
                .withHeader("X-Transaction-Id", equalTo(id.toString())));
        assertThat(statusOf(id)).isEqualTo(TransactionStatus.ANNULEE);
        capture(id, null).andExpect(status().isConflict());
    }

    @Test
    void a_cancel_during_an_outage_leaves_the_payment_authorized() throws Exception {
        UUID id = authorizedPayment();
        switchCancels(id, problem(503, "BANQUE_INDISPONIBLE"));
        cancel(id).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("BANQUE_INDISPONIBLE"));
        assertThat(statusOf(id)).isEqualTo(TransactionStatus.AUTORISEE);
    }

    @Test
    void only_the_owner_merchant_can_capture_or_cancel() throws Exception {
        UUID id = authorizedPayment();
        mvc.perform(post("/api/acquirer/payments/{id}/cancel", id).with(TestJwt.merchant(UUID.randomUUID())))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/acquirer/payments/{id}/capture", id).with(TestJwt.admin()))
                .andExpect(status().isForbidden());
        cancel(UUID.randomUUID()).andExpect(status().isNotFound());
        SWITCH.verify(0, postRequestedFor(urlMatching("/api/switch/(captures|authorizations/.*/cancel)")));
    }
}
