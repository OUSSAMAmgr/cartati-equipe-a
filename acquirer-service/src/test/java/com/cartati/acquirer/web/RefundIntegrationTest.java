package com.cartati.acquirer.web;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.repository.RefundRepository;
import com.cartati.acquirer.support.TestJwt;
import com.cartati.commons.transaction.TransactionStatus;

/** Remboursements par le commerçant : somme ≤ capturé, idempotence sur le refundId, liste. */
class RefundIntegrationTest extends SwitchStubIntegrationTest {

    @Autowired
    private PaymentRepository payments;
    @Autowired
    private RefundRepository refunds;

    @Test
    void a_partial_then_a_final_refund_are_relayed_and_listed() throws Exception {
        UUID tx = capturedPayment();
        UUID first = UUID.randomUUID();
        UUID last = UUID.randomUUID();
        switchRefunds(first, refunded(first, tx, 250, 250, "CAPTUREE"));
        switchRefunds(last, refunded(last, tx, 1000, 1250, "REMBOURSEE"));

        refund(tx, first, 250).andExpect(status().isCreated())
                .andExpect(header().string("X-Transaction-Id", tx.toString()))
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.refundId").value(first.toString()))
                .andExpect(jsonPath("$.amount").value(250))
                .andExpect(jsonPath("$.refundedTotal").value(250))
                .andExpect(jsonPath("$.paymentStatus").value("CAPTUREE"))
                .andExpect(jsonPath("$.reason").value("Article retourné"));
        refund(tx, last, 1000).andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentStatus").value("REMBOURSEE"));

        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/refunds"))
                .withHeader("X-Transaction-Id", equalTo(tx.toString()))
                .withHeader("Idempotency-Key", equalTo(first.toString()))
                .withRequestBody(equalToJson("{\"refundId\":\"" + first + "\",\"transactionId\":\"" + tx
                        + "\",\"amount\":250}")));
        var payment = payments.findById(tx).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.REMBOURSEE);
        assertThat(payment.getRefundedAmount()).isEqualTo(1250);
        mvc.perform(get("/api/acquirer/payments/{id}/refunds", tx).with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].refundId").value(first.toString()))
                .andExpect(jsonPath("$[1].refundedTotal").value(1250));
    }

    @Test
    void the_same_refund_is_replayed_and_a_different_one_with_the_same_key_is_a_conflict() throws Exception {
        UUID tx = capturedPayment();
        UUID refundId = UUID.randomUUID();
        switchRefunds(refundId, refunded(refundId, tx, 500, 500, "CAPTUREE"));
        String first = refund(tx, refundId, 500).andReturn().getResponse().getContentAsString();

        String replay = refund(tx, refundId, 500).andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(replay)).isEqualTo(json.readTree(first));
        refund(tx, refundId, 400).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/refunds")));
        assertThat(refunds.findByTransactionIdOrderByCreatedAt(tx)).hasSize(1);
    }

    @Test
    void refunds_never_exceed_the_captured_amount_and_need_a_captured_payment() throws Exception {
        UUID authorized = authorizedPayment();
        refund(authorized, UUID.randomUUID(), 100).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSITION_INTERDITE"));

        UUID tx = capturedPayment();
        UUID first = UUID.randomUUID();
        switchRefunds(first, refunded(first, tx, 1000, 1000, "CAPTUREE"));
        refund(tx, first, 1000);
        refund(tx, UUID.randomUUID(), 251).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REMBOURSEMENT_EXCESSIF"));

        // L'émetteur fait foi : un excès vu par lui seul (remboursement concurrent) est relayé
        UUID raced = UUID.randomUUID();
        switchRefunds(raced, problem(422, "REMBOURSEMENT_EXCESSIF"));
        refund(tx, raced, 250).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REMBOURSEMENT_EXCESSIF"));
        assertThat(payments.findById(tx).orElseThrow().getRefundedAmount()).isEqualTo(1000);
    }

    @Test
    void an_outage_is_a_503_and_the_same_refund_can_be_sent_again() throws Exception {
        UUID tx = capturedPayment();
        UUID refundId = UUID.randomUUID();
        switchRefunds(refundId, problem(503, "BANQUE_INDISPONIBLE"));
        refund(tx, refundId, 300).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BANQUE_INDISPONIBLE"));
        assertThat(refunds.findById(refundId)).isEmpty();

        switchRefunds(refundId, refunded(refundId, tx, 300, 300, "CAPTUREE"));
        refund(tx, refundId, 300).andExpect(status().isCreated()).andExpect(jsonPath("$.refundedTotal").value(300));
    }

    @Test
    void the_idempotency_key_is_required_and_must_be_the_refund_id_and_only_the_owner_refunds() throws Exception {
        UUID tx = capturedPayment();
        UUID refundId = UUID.randomUUID();
        String body = "{\"refundId\":\"" + refundId + "\",\"amount\":100}";
        mvc.perform(post("/api/acquirer/payments/{id}/refunds", tx).with(TestJwt.merchant(merchantUser))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/acquirer/payments/{id}/refunds", tx).with(TestJwt.merchant(merchantUser))
                        .header("Idempotency-Key", tx.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/acquirer/payments/{id}/refunds", tx).with(TestJwt.merchant(UUID.randomUUID()))
                        .header("Idempotency-Key", refundId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        SWITCH.verify(0, postRequestedFor(urlEqualTo("/api/switch/refunds")));
    }
}
