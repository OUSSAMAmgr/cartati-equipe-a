package com.cartati.acquirer.web;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.http.MediaType;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.acquirer.support.TestJwt;

/**
 * Traçage distribué (L16) : la trace reçue de la gateway se prolonge jusqu'au switch, bien que l'appel parte
 * d'un thread virtuel (TimeLimiter), et le transactionId voyage en baggage W3C.
 */
@AutoConfigureObservability(metrics = false)
class PaymentTracingIntegrationTest extends SwitchStubIntegrationTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    @Test
    void switch_call_continues_the_payment_trace_with_transaction_id_in_baggage() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, authorized(id));

        mvc.perform(post("/api/acquirer/payments").with(TestJwt.merchant(merchantUser))
                        .header("traceparent", "00-" + TRACE_ID + "-00f067aa0ba902b7-01")
                        .header("Idempotency-Key", id.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(PaymentFixtures.request(id, merchant.getMerchantId(), 1250))))
                .andExpect(status().isCreated());

        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/authorizations"))
                .withHeader("traceparent", matching("00-" + TRACE_ID + "-[0-9a-f]{16}-01"))
                .withHeader("baggage", containing("transactionId=" + id)));
    }
}
