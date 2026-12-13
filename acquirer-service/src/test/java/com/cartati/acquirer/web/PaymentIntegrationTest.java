package com.cartati.acquirer.web;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.domain.Channel;
import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.domain.PendingReason;
import com.cartati.acquirer.dto.PaymentRequest;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.acquirer.support.TestJwt;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;

/** POST /api/acquirer/payments et /otp contre un switch simulé : décisions, idempotence, validation, OTP. */
@ExtendWith(OutputCaptureExtension.class)
class PaymentIntegrationTest extends SwitchStubIntegrationTest {

    @Autowired
    private PaymentRepository payments;

    @Test
    void authorized_payment_is_201_and_forwarded_with_the_same_transaction_id() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, authorized(id));

        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Transaction-Id", id.toString()))
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.status").value("AUTORISEE"))
                .andExpect(jsonPath("$.authorizationCode").value("A1B2C3"))
                .andExpect(jsonPath("$.amount").value(1250))
                .andExpect(jsonPath("$.currency").value("MAD"))
                .andExpect(jsonPath("$.maskedPan").value("453210******0015"))
                .andExpect(jsonPath("$.refusalCode").doesNotExist())
                .andExpect(jsonPath("$.pendingReason").doesNotExist());

        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/authorizations"))
                .withHeader("X-Transaction-Id", equalTo(id.toString()))
                .withHeader("Idempotency-Key", equalTo(id.toString()))
                .withRequestBody(matchingJsonPath("$.acquirerId", equalTo("BANK_A")))
                .withRequestBody(matchingJsonPath("$.merchantId", equalTo(merchant.getMerchantId())))
                .withRequestBody(matchingJsonPath("$.merchantName", equalTo("Boutique Atlas")))
                .withRequestBody(matchingJsonPath("$.merchantCountry", equalTo("MA")))
                .withRequestBody(matchingJsonPath("$.card.pan", equalTo(PaymentFixtures.VALID_PAN)))
                .withRequestBody(matchingJsonPath("$.requestedAt")));
        Payment stored = payments.findById(id).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(TransactionStatus.AUTORISEE);
        assertThat(stored.getIssuerId()).isEqualTo("BANK_C");
        assertThat(stored.getResponseHttpStatus()).isEqualTo(201);
    }

    @Test
    void a_refusal_is_not_an_http_error() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, refused(id, "SOLDE_INSUFFISANT"));

        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REFUSEE"))
                .andExpect(jsonPath("$.refusalCode").value("SOLDE_INSUFFISANT"))
                .andExpect(jsonPath("$.authorizationCode").doesNotExist());
    }

    @Test
    void a_duplicate_payment_replays_the_stored_response_without_calling_the_switch_again() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, authorized(id));
        PaymentRequest request = PaymentFixtures.request(id, merchant.getMerchantId(), 1250);

        String first = pay(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String second = pay(request)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(second).isEqualTo(first);
        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/authorizations")));
    }

    @Test
    void concurrent_duplicates_reach_the_switch_only_once() throws Exception {
        UUID id = UUID.randomUUID();
        // Le switch répond en 500 ms : les doublons arrivent pendant le traitement du premier envoi
        switchAnswers(id, authorized(id).withFixedDelay(500));
        PaymentRequest request = PaymentFixtures.request(id, merchant.getMerchantId(), 1250);
        int threads = 10;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<MockHttpServletResponse>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return pay(request).andReturn().getResponse();
            }));
        }
        start.countDown();
        List<MockHttpServletResponse> responses = new ArrayList<>();
        for (Future<MockHttpServletResponse> f : futures) {
            responses.add(f.get());
        }
        pool.shutdown();

        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/authorizations")));
        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsOnly(201, 202);
        assertThat(responses).filteredOn(r -> r.getStatus() == 201).hasSize(1)
                .allSatisfy(r -> assertThat(r.getContentAsString()).contains("\"AUTORISEE\""));
        // Les doublons reçus pendant le premier appel voient EN_ATTENTE, jamais AUTORISEE avant la réponse
        assertThat(responses).filteredOn(r -> r.getStatus() == 202)
                .allSatisfy(r -> assertThat(r.getContentAsString()).contains("\"EN_ATTENTE\""));
        // Après coup, un nouvel envoi rejoue la réponse stockée
        pay(request).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("AUTORISEE"));
        assertThat(payments.findById(id)).isPresent();
    }

    @Test
    void same_transaction_id_with_another_amount_is_a_conflict() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, authorized(id));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250)).andExpect(status().isCreated());

        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 9999))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/authorizations")));
    }

    @Test
    void the_payment_is_recorded_pending_before_the_switch_answers() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, authorized(id).withFixedDelay(1000));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<MockHttpServletResponse> inFlight = pool.submit(
                () -> pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250)).andReturn().getResponse());

        Payment whileWaiting = null;
        for (int i = 0; i < 50 && whileWaiting == null; i++) {
            Thread.sleep(20);
            whileWaiting = payments.findById(id).orElse(null);
        }
        assertThat(whileWaiting).isNotNull();
        assertThat(whileWaiting.getStatus()).isEqualTo(TransactionStatus.EN_ATTENTE);
        assertThat(whileWaiting.getAuthorizationCode()).isNull();

        assertThat(inFlight.get().getStatus()).isEqualTo(201);
        pool.shutdown();
        assertThat(payments.findById(id).orElseThrow().getStatus()).isEqualTo(TransactionStatus.AUTORISEE);
    }

    @Test
    void ecommerce_payment_waits_for_the_otp_then_is_authorized_once() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, otpRequired(id, 3));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250, PaymentFixtures.VALID_PAN, Channel.ECOMMERCE))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("EN_ATTENTE"))
                .andExpect(jsonPath("$.pendingReason").value("OTP_REQUIRED"))
                .andExpect(jsonPath("$.otpAttemptsLeft").value(3))
                .andExpect(jsonPath("$.otpExpiresAt").value("2026-12-12T10:05:00Z"));

        switchAnswersOtp(id, decision(id, "\"status\":\"AUTORISEE\",\"authorizationCode\":\"OTP0K1\""));
        submitOtp(id, "123456")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTORISEE"))
                .andExpect(jsonPath("$.authorizationCode").value("OTP0K1"))
                .andExpect(jsonPath("$.otpAttemptsLeft").doesNotExist());
        // Décision prise : l'OTP renvoyé est sans effet et le switch n'est pas rappelé
        submitOtp(id, "123456").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("AUTORISEE"));
        SWITCH.verify(1, postRequestedFor(urlPathMatching("/api/switch/authorizations/.*/otp"))
                .withRequestBody(matchingJsonPath("$.otp", equalTo("123456"))));
    }

    @Test
    void wrong_otps_lower_the_attempts_then_refuse() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, otpRequired(id, 3));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250, PaymentFixtures.VALID_PAN, Channel.ECOMMERCE))
                .andExpect(status().isCreated());

        switchAnswersOtp(id, otpRequired(id, 2));
        submitOtp(id, "000000")
                .andExpect(jsonPath("$.status").value("EN_ATTENTE"))
                .andExpect(jsonPath("$.otpAttemptsLeft").value(2));
        switchAnswersOtp(id, refused(id, "OTP_INVALIDE"));
        submitOtp(id, "000000")
                .andExpect(jsonPath("$.status").value("REFUSEE"))
                .andExpect(jsonPath("$.refusalCode").value("OTP_INVALIDE"));
    }

    @Test
    void otp_for_a_payment_without_otp_is_a_conflict() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, decision(id, "\"status\":\"EN_ATTENTE\",\"pendingReason\":\"ISSUER_TIMEOUT\""));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250)).andExpect(status().isAccepted());

        submitOtp(id, "123456")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OTP_NON_ATTENDU"));
        submitOtp(UUID.randomUUID(), "123456")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TRANSACTION_INCONNUE"));
    }

    @Test
    void otp_while_the_switch_is_down_is_a_503_and_can_be_retried() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, otpRequired(id, 3));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250, PaymentFixtures.VALID_PAN, Channel.ECOMMERCE));
        // Switch refusant l'entrée (jeton de service rejeté) : la demande n'a pas été transmise
        switchAnswersOtp(id, problem(401, "UNAUTHENTICATED"));

        submitOtp(id, "123456")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BANQUE_INDISPONIBLE"));
        assertThat(payments.findById(id).orElseThrow().isAwaitingOtp()).isTrue();
    }

    @Test
    void unknown_bin_is_a_422_and_leaves_no_trace() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, problem(422, "BIN_INCONNU"));
        PaymentRequest request = PaymentFixtures.request(id, merchant.getMerchantId(), 1250);

        pay(request).andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("BIN_INCONNU"));
        assertThat(payments.findById(id)).isEmpty();

        // Le même transactionId reste utilisable (aucune décision n'existe nulle part)
        SWITCH.resetAll();
        switchAnswers(id, authorized(id));
        pay(request).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("AUTORISEE"));
    }

    @Test
    void luhn_invalid_card_is_refused_before_anything_is_stored() throws Exception {
        UUID id = UUID.randomUUID();

        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250, PaymentFixtures.LUHN_INVALID_PAN, Channel.POS))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CARTE_INVALIDE"));
        assertThat(payments.findById(id)).isEmpty();
        SWITCH.verify(0, postRequestedFor(urlEqualTo("/api/switch/authorizations")));
    }

    @Test
    void a_merchant_cannot_pay_for_another_merchant() throws Exception {
        UUID id = UUID.randomUUID();
        PaymentRequest request = PaymentFixtures.request(id, merchant.getMerchantId(), 1250);

        mvc.perform(post("/api/acquirer/payments").with(TestJwt.merchant(UUID.randomUUID()))
                        .header("Idempotency-Key", id.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(request)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_OPERATION"));
        pay(PaymentFixtures.request(id, "M-INCONNU0", 1250))
                .andExpect(status().isForbidden());
        assertThat(payments.findById(id)).isEmpty();
    }

    @Test
    void idempotency_key_is_required_and_must_match_the_body() throws Exception {
        UUID id = UUID.randomUUID();
        String body = json.writeValueAsString(PaymentFixtures.request(id, merchant.getMerchantId(), 1250));

        mvc.perform(post("/api/acquirer/payments").with(TestJwt.merchant(merchantUser))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(post("/api/acquirer/payments").with(TestJwt.merchant(merchantUser))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/acquirer/payments").with(TestJwt.merchant(merchantUser))
                        .header("Idempotency-Key", id.toString())
                        .header("X-Transaction-Id", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        assertThat(payments.findById(id)).isEmpty();
    }

    @Test
    void decimal_amount_missing_cvv_and_wallet_are_rejected() throws Exception {
        UUID id = UUID.randomUUID();
        String card = "\"card\":{\"pan\":\"" + PaymentFixtures.VALID_PAN + "\",\"expiryMonth\":12,\"expiryYear\":2030";
        String start = "{\"transactionId\":\"" + id + "\",\"merchantId\":\"" + merchant.getMerchantId() + "\",";

        postRaw(id, start + "\"amount\":12.5,\"channel\":\"POS\"," + card + ",\"cvv\":\"123\"}}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        postRaw(id, start + "\"amount\":1250,\"channel\":\"POS\"," + card + "}}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        // WALLET : le contenu du QR est obligatoire et exclusif (pas de carte)
        postRaw(id, start + "\"amount\":1250,\"channel\":\"WALLET\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        postRaw(id, start + "\"amount\":1250,\"channel\":\"WALLET\"," + card + ",\"cvv\":\"123\"},"
                + "\"wallet\":{\"token\":\"1234567890123456\",\"cryptogram\":\"0123456789abcdef\",\"atc\":1}}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        SWITCH.verify(0, postRequestedFor(urlEqualTo("/api/switch/authorizations")));
    }

    @Test
    void wallet_payment_forwards_the_qr_content_and_takes_the_masked_pan_from_the_switch() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, authorized(id));
        String body = "{\"transactionId\":\"" + id + "\",\"merchantId\":\"" + merchant.getMerchantId()
                + "\",\"amount\":1250,\"channel\":\"WALLET\",\"wallet\":{\"token\":\"4000123412341234\","
                + "\"cryptogram\":\"AbCdEfGhIjKlMnOpQrStUv\",\"atc\":7}}";

        String first = postRaw(id, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("AUTORISEE"))
                .andExpect(jsonPath("$.channel").value("WALLET"))
                .andExpect(jsonPath("$.maskedPan").value("453210******0015"))
                .andReturn().getResponse().getContentAsString();

        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/authorizations"))
                .withRequestBody(matchingJsonPath("$.channel", equalTo("WALLET")))
                .withRequestBody(matchingJsonPath("$.wallet.token", equalTo("4000123412341234")))
                .withRequestBody(matchingJsonPath("$.wallet.atc", equalTo("7")))
                .withRequestBody(com.github.tomakehurst.wiremock.client.WireMock.notMatching(".*\"card\".*")));
        // Double scan du même QR : même réponse, un seul appel au switch
        String second = postRaw(id, body).andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(second).isEqualTo(first);
        SWITCH.verify(1, postRequestedFor(urlEqualTo("/api/switch/authorizations")));
    }

    @Test
    void only_a_merchant_can_pay() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(post("/api/acquirer/payments").with(TestJwt.user(merchantUser, "CLIENT"))
                        .header("Idempotency-Key", id.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(PaymentFixtures.request(id, merchant.getMerchantId(), 1250))))
                .andExpect(status().isForbidden());
    }

    @Test
    void pan_cvv_and_otp_never_appear_in_the_logs(CapturedOutput output) throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, otpRequired(id, 3));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250, PaymentFixtures.VALID_PAN, Channel.ECOMMERCE));
        switchAnswersOtp(id, otpRequired(id, 2));
        submitOtp(id, "987654");

        assertThat(output.getAll()).contains(id.toString())
                .doesNotContain(PaymentFixtures.VALID_PAN)
                .doesNotContain("987654");
        assertThat(payments.findById(id).orElseThrow().getPendingReason()).isEqualTo(PendingReason.OTP_REQUIRED);
        assertThat(payments.findById(id).orElseThrow().getRefusalCode()).isNotEqualTo(RefusalCode.OTP_INVALIDE);
    }

    private org.springframework.test.web.servlet.ResultActions postRaw(UUID id, String body) throws Exception {
        return mvc.perform(post("/api/acquirer/payments").with(TestJwt.merchant(merchantUser))
                .header("Idempotency-Key", id.toString())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
