package com.cartati.acquirer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.cartati.commons.transaction.IllegalTransitionException;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;

class PaymentTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

    private static Payment newPayment() {
        return Payment.create(new Payment.Request(UUID.randomUUID(), "M-TEST", "CMD-1", Channel.POS, 1250, "MAD",
                "453210******0015"), "hash", NOW);
    }

    @Test
    void a_new_payment_is_pending_never_authorized() {
        Payment payment = newPayment();

        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.EN_ATTENTE);
        assertThat(payment.getAuthorizationCode()).isNull();
        assertThat(payment.hasStoredResponse()).isFalse();
    }

    @Test
    void a_switch_timeout_keeps_the_payment_pending() {
        Payment payment = newPayment();

        payment.markSwitchTimeout(10_000L, NOW);

        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.EN_ATTENTE);
        assertThat(payment.getPendingReason()).isEqualTo(PendingReason.ISSUER_TIMEOUT);
        assertThat(payment.isAwaitingSwitchDecision()).isTrue();
    }

    @Test
    void an_explicit_decision_after_a_timeout_is_accepted() {
        Payment payment = newPayment();
        payment.markSwitchTimeout(10_000L, NOW);

        payment.applyDecision(SwitchDecision.authorized("A1B2C3"), null, NOW.plusSeconds(5));

        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.AUTORISEE);
        assertThat(payment.getPendingReason()).isNull();
        assertThat(payment.getAuthorizationCode()).isEqualTo("A1B2C3");
    }

    @Test
    void a_decided_payment_cannot_be_decided_again() {
        Payment payment = newPayment();
        payment.applyDecision(SwitchDecision.refused(RefusalCode.SOLDE_INSUFFISANT), 10L, NOW);

        assertThatThrownBy(() -> payment.applyDecision(SwitchDecision.authorized("A1B2C3"), 10L, NOW))
                .isInstanceOf(IllegalTransitionException.class);
        assertThatThrownBy(() -> payment.markSwitchTimeout(10L, NOW))
                .isInstanceOf(IllegalTransitionException.class);
    }

    @Test
    void wrong_otp_keeps_pending_with_fewer_attempts() {
        Payment payment = newPayment();
        payment.applyDecision(SwitchDecision.otpRequired(NOW.plusSeconds(300), 3), 10L, NOW);
        assertThat(payment.isAwaitingOtp()).isTrue();

        payment.applyDecision(SwitchDecision.otpRequired(null, 2), 10L, NOW);

        assertThat(payment.getOtpAttemptsLeft()).isEqualTo(2);
        assertThat(payment.getOtpExpiresAt()).isEqualTo(NOW.plusSeconds(300));
    }

    @Test
    void authorized_without_code_or_refused_without_code_is_incoherent() {
        assertThatThrownBy(() -> new SwitchDecision(TransactionStatus.AUTORISEE, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SwitchDecision(TransactionStatus.REFUSEE, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new SwitchDecision(TransactionStatus.EN_ATTENTE, null, null, null, null, null, null).pendingReason())
                .isEqualTo(PendingReason.ISSUER_TIMEOUT);
    }

    @Test
    void only_the_first_response_is_remembered() {
        Payment payment = newPayment();

        payment.rememberResponse(202, "{\"first\":true}");
        payment.rememberResponse(201, "{\"second\":true}");

        assertThat(payment.getResponseHttpStatus()).isEqualTo(202);
        assertThat(payment.getResponseBody()).isEqualTo("{\"first\":true}");
    }

    @Test
    void an_authorized_payment_is_captured_once_for_at_most_its_amount() {
        Payment payment = newPayment();
        payment.applyDecision(SwitchDecision.authorized("A1B2C3"), 10L, NOW);
        assertThatThrownBy(() -> payment.capture(payment.getAmount() + 1, NOW)).isInstanceOf(IllegalArgumentException.class);

        payment.capture(payment.getAmount(), NOW.plusSeconds(5));

        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.CAPTUREE);
        assertThat(payment.isCaptured()).isTrue();
        assertThatThrownBy(() -> payment.capture(1, NOW)).isInstanceOf(IllegalTransitionException.class);
        assertThatThrownBy(() -> payment.cancel(NOW)).isInstanceOf(IllegalTransitionException.class);
    }

    @Test
    void only_an_authorized_payment_can_be_cancelled() {
        Payment authorized = newPayment();
        authorized.applyDecision(SwitchDecision.authorized("A1B2C3"), 10L, NOW);
        authorized.cancel(NOW);
        assertThat(authorized.getStatus()).isEqualTo(TransactionStatus.ANNULEE);

        Payment refused = newPayment();
        refused.applyDecision(SwitchDecision.refused(RefusalCode.SOLDE_INSUFFISANT), 10L, NOW);
        assertThatThrownBy(() -> refused.cancel(NOW)).isInstanceOf(IllegalTransitionException.class);
    }

    @Test
    void the_refunded_total_of_the_bank_never_goes_down_and_a_full_refund_is_final() {
        Payment payment = newPayment();
        payment.applyDecision(SwitchDecision.authorized("A1B2C3"), 10L, NOW);
        payment.capture(payment.getAmount(), NOW);

        payment.applyRefund(300, TransactionStatus.CAPTUREE, NOW);
        payment.applyRefund(100, TransactionStatus.CAPTUREE, NOW);
        assertThat(payment.getRefundedAmount()).isEqualTo(300);
        payment.applyRefund(payment.getAmount(), TransactionStatus.REMBOURSEE, NOW);
        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.REMBOURSEE);
        assertThatThrownBy(() -> payment.applyRefund(payment.getAmount() + 1, TransactionStatus.REMBOURSEE, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
