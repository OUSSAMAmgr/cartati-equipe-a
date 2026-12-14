package com.cartati.acquirer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.acquirer.support.SwitchViews;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;

/** Récupération des paiements EN_ATTENTE par relecture du journal du switch (passage appelé directement). */
class PaymentRecoveryIntegrationTest extends SwitchStubIntegrationTest {

    @Autowired
    PaymentRecovery recovery;
    @Autowired
    PaymentRepository payments;
    @Autowired
    JdbcTemplate jdbc;

    /** Paiement laissé EN_ATTENTE ISSUER_TIMEOUT par un switch en erreur ambiguë (500). */
    private UUID pendingAfterTimeout() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, problem(500, "INTERNAL_ERROR"));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250)).andExpect(status().isAccepted());
        return id;
    }

    /** Crash d'acquirer-service entre l'inscription EN_ATTENTE et la décision : ni motif, ni réponse stockée. */
    private UUID crashedBeforeDecision() throws Exception {
        UUID id = pendingAfterTimeout();
        jdbc.update("UPDATE payments SET pending_reason = NULL, response_http_status = NULL, response_body = NULL "
                + "WHERE transaction_id = ?", id);
        return id;
    }

    private Payment payment(UUID id) {
        return payments.findById(id).orElseThrow();
    }

    private void age(UUID id, String interval) {
        jdbc.update("UPDATE payments SET created_at = now() - interval '" + interval + "', updated_at = now() - interval '"
                + interval + "' WHERE transaction_id = ?", id);
    }

    @Test
    void a_cancellation_found_in_the_switch_journal_is_applied() throws Exception {
        UUID id = pendingAfterTimeout();
        switchJournalAnswers(id, SwitchViews.view(id, "\"status\":\"ANNULEE\",\"reversalStatus\":\"ACKNOWLEDGED\""));

        assertThat(recovery.recover(id)).isTrue();
        assertThat(payment(id).getStatus()).isEqualTo(TransactionStatus.ANNULEE);
        assertThat(recovery.recover(id)).isFalse();
    }

    @Test
    void a_switch_still_waiting_for_the_issuer_changes_nothing() throws Exception {
        UUID id = pendingAfterTimeout();
        switchJournalAnswers(id, SwitchViews.view(id,
                "\"status\":\"EN_ATTENTE\",\"pendingReason\":\"ISSUER_TIMEOUT\",\"reversalStatus\":\"PENDING\""));

        assertThat(recovery.recover(id)).isFalse();
        assertThat(payment(id).getStatus()).isEqualTo(TransactionStatus.EN_ATTENTE);
    }

    @Test
    void a_payment_lost_in_a_crash_gets_the_switch_decision_and_its_replayable_response() throws Exception {
        UUID id = crashedBeforeDecision();
        switchJournalAnswers(id, SwitchViews.view(id,
                "\"status\":\"AUTORISEE\",\"authorizationCode\":\"LATE01\",\"reversalStatus\":\"NONE\""));

        assertThat(recovery.recover(id)).isTrue();
        // Le client qui renvoie sa requête reçoit la décision, plus jamais un « en attente »
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.status").value("AUTORISEE"))
                .andExpect(jsonPath("$.authorizationCode").value("LATE01"));
    }

    @Test
    void a_payment_the_switch_never_received_is_refused_only_after_the_grace_period() throws Exception {
        UUID id = crashedBeforeDecision();
        switchJournalAnswers(id, problem(404, "TRANSACTION_INCONNUE"));

        assertThat(recovery.recover(id)).isFalse();
        assertThat(payment(id).getStatus()).isEqualTo(TransactionStatus.EN_ATTENTE);

        age(id, "10 minutes");
        assertThat(recovery.recover(id)).isTrue();
        assertThat(payment(id).getStatus()).isEqualTo(TransactionStatus.REFUSEE);
        assertThat(payment(id).getRefusalCode()).isEqualTo(RefusalCode.BANQUE_INDISPONIBLE);
    }

    @Test
    void an_unreachable_switch_never_authorizes_by_default() throws Exception {
        UUID id = pendingAfterTimeout();
        switchJournalAnswers(id, problem(503, "SERVICE_INDISPONIBLE"));

        assertThat(recovery.recover(id)).isFalse();
        assertThat(payment(id).getStatus()).isEqualTo(TransactionStatus.EN_ATTENTE);
    }

    @Test
    void a_pass_only_rereads_payments_left_unchanged_long_enough() throws Exception {
        UUID fresh = pendingAfterTimeout();
        UUID old = pendingAfterTimeout();
        age(old, "1 minute");
        switchJournalAnswers(fresh, SwitchViews.view(fresh, "\"status\":\"ANNULEE\",\"reversalStatus\":\"ACKNOWLEDGED\""));
        switchJournalAnswers(old, SwitchViews.view(old, "\"status\":\"ANNULEE\",\"reversalStatus\":\"ACKNOWLEDGED\""));

        recovery.recoverBatch();

        assertThat(payment(old).getStatus()).isEqualTo(TransactionStatus.ANNULEE);
        assertThat(payment(fresh).getStatus()).isEqualTo(TransactionStatus.EN_ATTENTE);
    }
}
