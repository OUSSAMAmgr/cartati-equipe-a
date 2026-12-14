package com.cartati.acquirer.event;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.domain.PendingReason;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.acquirer.support.TestJwt;
import com.cartati.commons.kafka.CartatiTopics;
import com.cartati.commons.kafka.InvalidEventException;
import com.cartati.commons.transaction.TransactionStatus;

/** Statuts du switch reçus par payment.status (consommateur appelé directement, sans Kafka). */
class SwitchStatusIntegrationTest extends SwitchStubIntegrationTest {

    @Autowired
    SwitchStatusHandler handler;
    @Autowired
    SwitchStatusListener listener;
    @Autowired
    PaymentRepository payments;

    private UUID pendingAfterTimeout() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, problem(500, "INTERNAL_ERROR"));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250)).andExpect(status().isAccepted());
        return id;
    }

    private static PaymentStatusChanged event(UUID id, EventSource source, TransactionStatus status, String code) {
        return new PaymentStatusChanged(UUID.randomUUID(), "PaymentStatusChanged", id, source, status, null,
                status == TransactionStatus.EN_ATTENTE ? PendingReason.ISSUER_TIMEOUT : null, code, "BANK_C",
                Instant.now());
    }

    private TransactionStatus statusOf(UUID id) {
        return payments.findById(id).orElseThrow().getStatus();
    }

    @Test
    void the_cancellation_published_by_the_switch_ends_the_pending_payment() throws Exception {
        UUID id = pendingAfterTimeout();
        PaymentStatusChanged cancelled = event(id, EventSource.SWITCH, TransactionStatus.ANNULEE, null);

        handler.handle(cancelled);
        handler.handle(cancelled);

        mvc.perform(get("/api/acquirer/payments/{id}", id).with(TestJwt.merchant(merchantUser)))
                .andExpect(jsonPath("$.status").value("ANNULEE"));
        // Statut final : l'écran « en attente » ne relit plus le journal du switch
        SWITCH.verify(0, getRequestedFor(urlEqualTo("/api/switch/transactions/" + id)));
    }

    @Test
    void an_older_event_never_moves_a_decided_payment_back() throws Exception {
        UUID id = pendingAfterTimeout();
        handler.handle(event(id, EventSource.SWITCH, TransactionStatus.AUTORISEE, "LATE01"));
        handler.handle(event(id, EventSource.SWITCH, TransactionStatus.EN_ATTENTE, null));
        handler.handle(event(id, EventSource.SWITCH, TransactionStatus.ANNULEE, null));

        assertThat(statusOf(id)).isEqualTo(TransactionStatus.AUTORISEE);
    }

    @Test
    void issuer_events_and_unknown_payments_are_ignored_and_unreadable_ones_rejected() throws Exception {
        UUID id = pendingAfterTimeout();
        String issuerAck = json.writeValueAsString(event(id, EventSource.ISSUER, TransactionStatus.ANNULEE, null));
        listener.onStatus(new ConsumerRecord<>(CartatiTopics.PAYMENT_STATUS, 0, 0, id.toString(), issuerAck));
        handler.handle(event(UUID.randomUUID(), EventSource.SWITCH, TransactionStatus.ANNULEE, null));

        assertThat(statusOf(id)).isEqualTo(TransactionStatus.EN_ATTENTE);
        assertThatThrownBy(() -> listener.onStatus(new ConsumerRecord<>(CartatiTopics.PAYMENT_STATUS, 0, 0,
                id.toString(), "{\"source\":\"SWITCH\"}"))).isInstanceOf(InvalidEventException.class);
        String authorizedWithoutCode = json.writeValueAsString(event(id, EventSource.SWITCH, TransactionStatus.AUTORISEE, null));
        assertThatThrownBy(() -> listener.onStatus(new ConsumerRecord<>(CartatiTopics.PAYMENT_STATUS, 0, 0,
                id.toString(), authorizedWithoutCode))).isInstanceOf(InvalidEventException.class);
        assertThat(statusOf(id)).isEqualTo(TransactionStatus.EN_ATTENTE);
    }
}
