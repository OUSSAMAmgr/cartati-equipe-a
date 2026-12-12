package com.cartati.acquirer.switching;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.config.AcquirerProperties;
import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.domain.PendingReason;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.http.Fault;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;

/**
 * Critère d'acceptation du lot L08 : switch muet → EN_ATTENTE (jamais AUTORISEE), dans le budget A→B.
 * Budget de test : {@code cartati.acquirer.switch-timeout} = 2 s (production : 10 s, même mécanisme).
 */
class SwitchResilienceIntegrationTest extends SwitchStubIntegrationTest {

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private AcquirerProperties properties;

    @Autowired
    private ResilientSwitchGateway gateway;

    @Test
    void a_silent_switch_leaves_the_payment_pending_within_the_budget() throws Exception {
        UUID id = UUID.randomUUID();
        // Le switch finit par autoriser, mais trop tard : cette réponse ne doit jamais être utilisée
        switchAnswers(id, authorized(id).withFixedDelay(6000));
        Duration budget = properties.switchTimeout();

        long start = System.nanoTime();
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("EN_ATTENTE"))
                .andExpect(jsonPath("$.pendingReason").value("ISSUER_TIMEOUT"))
                .andExpect(jsonPath("$.authorizationCode").doesNotExist());
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isGreaterThanOrEqualTo(budget.minusMillis(100)).isLessThan(budget.plusMillis(1500));
        Payment payment = payments.findById(id).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.EN_ATTENTE);
        assertThat(payment.getPendingReason()).isEqualTo(PendingReason.ISSUER_TIMEOUT);
        assertThat(payment.getResponseHttpStatus()).isEqualTo(202);
    }

    @Test
    void a_switch_that_never_answers_at_all_also_leaves_the_payment_pending() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));

        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("EN_ATTENTE"))
                .andExpect(jsonPath("$.pendingReason").value("ISSUER_TIMEOUT"));
    }

    @Test
    void a_switch_error_after_reception_is_ambiguous_so_pending() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, problem(500, "INTERNAL_ERROR"));

        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("EN_ATTENTE"));
    }

    @Test
    void an_incoherent_answer_is_never_taken_as_authorized() throws Exception {
        UUID id = UUID.randomUUID();
        // AUTORISEE sans code d'autorisation, puis réponse d'une autre transaction
        switchAnswers(id, decision(id, "\"status\":\"AUTORISEE\""));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250))
                .andExpect(jsonPath("$.status").value("EN_ATTENTE"));

        UUID other = UUID.randomUUID();
        switchAnswers(other, authorized(UUID.randomUUID()));
        pay(PaymentFixtures.request(other, merchant.getMerchantId(), 1250))
                .andExpect(jsonPath("$.status").value("EN_ATTENTE"));
    }

    @Test
    void a_failing_switch_opens_the_circuit_then_payments_are_refused_immediately() throws Exception {
        SWITCH.stubFor(WireMock.post(urlEqualTo("/api/switch/authorizations"))
                .willReturn(aResponse().withStatus(503)));
        // Fenêtre de test : 4 appels, 50 % d'échecs → ouverture
        for (int i = 0; i < 4; i++) {
            pay(PaymentFixtures.request(UUID.randomUUID(), merchant.getMerchantId(), 1250))
                    .andExpect(jsonPath("$.status").value("EN_ATTENTE"));
        }
        assertThat(gateway.circuitState()).isEqualTo(CircuitBreaker.State.OPEN);

        UUID id = UUID.randomUUID();
        long start = System.nanoTime();
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REFUSEE"))
                .andExpect(jsonPath("$.refusalCode").value("BANQUE_INDISPONIBLE"));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(500));
        SWITCH.verify(4, postRequestedFor(urlEqualTo("/api/switch/authorizations")));
        assertThat(payments.findById(id).orElseThrow().getRefusalCode()).isEqualTo(RefusalCode.BANQUE_INDISPONIBLE);
    }

    @Test
    void refusals_of_the_switch_do_not_open_the_circuit() throws Exception {
        for (int i = 0; i < 5; i++) {
            UUID id = UUID.randomUUID();
            switchAnswers(id, problem(422, "BIN_INCONNU"));
            pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250)).andExpect(status().isUnprocessableEntity());
        }
        assertThat(gateway.circuitState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}
