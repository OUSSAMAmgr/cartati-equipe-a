package com.cartati.acquirer.event;

import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import com.cartati.acquirer.KafkaIntegrationTest;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.support.Contracts;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.commons.kafka.CartatiTopics;
import com.cartati.commons.transaction.TransactionStatus;

/** Statut du switch reçu par un vrai Kafka. */
class SwitchStatusKafkaIntegrationTest extends KafkaIntegrationTest {

    @Autowired
    KafkaTemplate<String, String> kafka;
    @Autowired
    PaymentRepository payments;

    @Test
    void a_pending_payment_is_cancelled_when_the_switch_publishes_its_cancellation() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, problem(500, "INTERNAL_ERROR"));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250)).andExpect(status().isAccepted());

        String event = "{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"PaymentStatusChanged\","
                + "\"transactionId\":\"" + id + "\",\"source\":\"SWITCH\",\"status\":\"ANNULEE\","
                + "\"reversalStatus\":\"ACKNOWLEDGED\",\"issuerId\":\"BANK_C\",\"amount\":1250,\"currency\":\"MAD\","
                + "\"occurredAt\":\"" + Instant.now() + "\"}";
        Contracts.assertValidEvent(CartatiTopics.PAYMENT_STATUS, event);
        kafka.send(CartatiTopics.PAYMENT_STATUS, id.toString(), event).get();

        await().atMost(Duration.ofSeconds(30))
                .until(() -> payments.findById(id).orElseThrow().getStatus() == TransactionStatus.ANNULEE);
    }
}
