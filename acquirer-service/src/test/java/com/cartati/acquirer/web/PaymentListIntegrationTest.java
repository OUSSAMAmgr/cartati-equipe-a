package com.cartati.acquirer.web;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.domain.Merchant;
import com.cartati.acquirer.repository.MerchantRepository;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.acquirer.support.SwitchViews;
import com.cartati.acquirer.support.TestJwt;

/** Espace commerçant (CFL-81) : liste filtrable et cloisonnée, historique des statuts du détail. */
class PaymentListIntegrationTest extends SwitchStubIntegrationTest {

    @Autowired
    private MerchantRepository merchants;

    private UUID paid(long amount, boolean authorized) throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, authorized ? authorized(id) : refused(id, "SOLDE_INSUFFISANT"));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), amount)).andExpect(status().isCreated());
        return id;
    }

    @Test
    void merchant_lists_its_own_payments_most_recent_first_with_filters() throws Exception {
        UUID small = paid(500, true);
        UUID refused = paid(2000, false);
        UUID big = paid(9000, true);

        mvc.perform(get("/api/acquirer/payments").with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].transactionId").value(big.toString()))
                .andExpect(jsonPath("$.content[2].transactionId").value(small.toString()))
                .andExpect(jsonPath("$.content[0].statusHistory").doesNotExist());

        mvc.perform(get("/api/acquirer/payments").param("status", "REFUSEE").with(TestJwt.merchant(merchantUser)))
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].transactionId").value(refused.toString()));
        mvc.perform(get("/api/acquirer/payments").param("minAmount", "1000").param("maxAmount", "5000")
                        .with(TestJwt.merchant(merchantUser)))
                .andExpect(jsonPath("$.content[*].amount", everyItem(is(2000))));
        mvc.perform(get("/api/acquirer/payments").param("from", Instant.now().plusSeconds(60).toString())
                        .with(TestJwt.merchant(merchantUser)))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/acquirer/payments").param("size", "2").with(TestJwt.merchant(merchantUser)))
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.totalPages").value(2));
    }

    @Test
    void a_merchant_never_sees_another_merchants_payments_but_the_back_office_does() throws Exception {
        paid(700, true);
        UUID otherUser = UUID.randomUUID();
        Merchant other = merchants.save(Merchant.create(otherUser, "Autre boutique", "MA", null, null, Instant.now()));

        // Le filtre merchantId d'un MERCHANT est ignoré : il reste cloisonné sur son commerçant
        mvc.perform(get("/api/acquirer/payments").param("merchantId", merchant.getMerchantId())
                        .with(TestJwt.merchant(otherUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        mvc.perform(get("/api/acquirer/payments").param("merchantId", merchant.getMerchantId()).with(TestJwt.admin()))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/acquirer/payments").param("merchantId", merchant.getMerchantId())
                        .with(TestJwt.user(UUID.randomUUID(), "AGENT")))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/acquirer/payments").param("merchantId", other.getMerchantId()).with(TestJwt.admin()))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/acquirer/payments").with(TestJwt.user(UUID.randomUUID(), "CLIENT")))
                .andExpect(status().isForbidden());
    }

    @Test
    void detail_carries_the_status_history_in_order() throws Exception {
        UUID id = UUID.randomUUID();
        switchAnswers(id, otpRequired(id, 3));
        switchAnswersOtp(id, authorized(id));
        pay(PaymentFixtures.request(id, merchant.getMerchantId(), 1250, PaymentFixtures.VALID_PAN,
                com.cartati.acquirer.domain.Channel.ECOMMERCE));
        submitOtp(id, "123456").andExpect(jsonPath("$.status").value("AUTORISEE"));
        switchCaptures(SwitchViews.captured(id, 1250, 0, "CAPTUREE"));
        capture(id, null).andExpect(status().isOk());

        mvc.perform(get("/api/acquirer/payments/{id}", id).with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusHistory", hasSize(4)))
                .andExpect(jsonPath("$.statusHistory[0].status").value("EN_ATTENTE"))
                .andExpect(jsonPath("$.statusHistory[1].pendingReason").value("OTP_REQUIRED"))
                .andExpect(jsonPath("$.statusHistory[2].status").value("AUTORISEE"))
                .andExpect(jsonPath("$.statusHistory[3].status").value("CAPTUREE"))
                .andExpect(jsonPath("$.statusHistory[3].at").isNotEmpty());
        // Un agent du back-office consulte aussi le détail
        mvc.perform(get("/api/acquirer/payments/{id}", id).with(TestJwt.user(UUID.randomUUID(), "AGENT")))
                .andExpect(status().isOk());
    }
}
