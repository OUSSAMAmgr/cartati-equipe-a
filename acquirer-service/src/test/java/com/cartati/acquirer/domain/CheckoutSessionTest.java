package com.cartati.acquirer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class CheckoutSessionTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    private final Merchant merchant = Merchant.create(UUID.randomUUID(), "Boutique", "MA", null, null, NOW);

    @Test
    void open_fixes_merchant_amount_and_generates_ids_and_a_token() {
        CheckoutSession.Opened opened = CheckoutSession.open(merchant, 4990, "MAD", "CMD-1", NOW);

        CheckoutSession session = opened.session();
        assertThat(session.getMerchantId()).isEqualTo(merchant.getMerchantId());
        assertThat(session.getAmount()).isEqualTo(4990);
        assertThat(session.getTransactionId()).isNotNull().isNotEqualTo(session.getSessionId());
        assertThat(session.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(opened.token()).hasSizeGreaterThanOrEqualTo(40);
    }

    @Test
    void only_the_issued_token_is_accepted() {
        CheckoutSession.Opened opened = CheckoutSession.open(merchant, 100, "MAD", null, NOW);

        assertThat(opened.session().acceptsToken(opened.token())).isTrue();
        assertThat(opened.session().acceptsToken(opened.token() + "x")).isFalse();
        assertThat(opened.session().acceptsToken(null)).isFalse();
        assertThat(opened.session().acceptsToken(" ")).isFalse();
    }

    @Test
    void two_sessions_never_share_a_token_or_a_transaction_id() {
        CheckoutSession.Opened a = CheckoutSession.open(merchant, 100, "MAD", null, NOW);
        CheckoutSession.Opened b = CheckoutSession.open(merchant, 100, "MAD", null, NOW);

        assertThat(a.token()).isNotEqualTo(b.token());
        assertThat(a.session().getTransactionId()).isNotEqualTo(b.session().getTransactionId());
        assertThat(a.session().acceptsToken(b.token())).isFalse();
    }

    @Test
    void payment_window_is_15_minutes_and_consultation_24_hours() {
        CheckoutSession session = CheckoutSession.open(merchant, 100, "MAD", null, NOW).session();

        assertThat(session.isOpenForPayment(NOW.plus(Duration.ofMinutes(14)))).isTrue();
        assertThat(session.isOpenForPayment(NOW.plus(Duration.ofMinutes(15)))).isFalse();
        assertThat(session.isConsultable(NOW.plus(Duration.ofHours(23)))).isTrue();
        assertThat(session.isConsultable(NOW.plus(Duration.ofHours(24)))).isFalse();
    }

    @Test
    void non_positive_amount_is_rejected() {
        assertThatThrownBy(() -> CheckoutSession.open(merchant, 0, "MAD", null, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void merchant_gets_a_distinct_publishable_key() {
        Merchant other = Merchant.create(UUID.randomUUID(), "Autre", "MA", null, null, NOW);
        assertThat(merchant.getPublishableKey()).matches("pk_[0-9a-f]{32}").isNotEqualTo(other.getPublishableKey());
    }
}
