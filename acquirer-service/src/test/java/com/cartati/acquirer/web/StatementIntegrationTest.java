package com.cartati.acquirer.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import com.cartati.acquirer.SwitchStubIntegrationTest;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.support.PaymentFixtures;
import com.cartati.acquirer.support.TestJwt;

/** Relevé journalier : totaux des 6 statuts, remboursements du jour, net, export CSV, droits. */
class StatementIntegrationTest extends SwitchStubIntegrationTest {

    @Autowired
    private PaymentRepository payments;

    private String today(UUID anyPayment) {
        return LocalDate.ofInstant(payments.findById(anyPayment).orElseThrow().getCreatedAt(), ZoneOffset.UTC).toString();
    }

    private ResultActions statement(String date, String accept) throws Exception {
        return mvc.perform(get("/api/acquirer/statements/daily").param("date", date)
                .with(TestJwt.merchant(merchantUser)).header("Accept", accept));
    }

    /** Un paiement de chaque sorte : capturé puis remboursé en partie, autorisé, refusé, annulé. */
    private UUID dayOfActivity() throws Exception {
        UUID captured = capturedPayment();
        UUID refundId = UUID.randomUUID();
        switchRefunds(refundId, refunded(refundId, captured, 250, 250, "CAPTUREE"));
        refund(captured, refundId, 250);
        authorizedPayment();
        UUID refused = UUID.randomUUID();
        switchAnswers(refused, refused(refused, "SOLDE_INSUFFISANT"));
        pay(PaymentFixtures.request(refused, merchant.getMerchantId(), 4000));
        UUID cancelled = authorizedPayment();
        switchCancels(cancelled, com.cartati.acquirer.support.SwitchViews.captured(cancelled, 0, 0, "ANNULEE"));
        cancel(cancelled).andExpect(status().isOk());
        return captured;
    }

    @Test
    void the_statement_totals_every_status_with_the_refunds_and_the_net_of_the_day() throws Exception {
        String day = today(dayOfActivity());

        statement(day, "application/json")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merchantId").value(merchant.getMerchantId()))
                .andExpect(jsonPath("$.date").value(day))
                .andExpect(jsonPath("$.currency").value("MAD"))
                .andExpect(jsonPath("$.totals.length()").value(6))
                .andExpect(jsonPath("$.totals[?(@.status=='CAPTUREE')].count").value(1))
                .andExpect(jsonPath("$.totals[?(@.status=='CAPTUREE')].amount").value(1250))
                .andExpect(jsonPath("$.totals[?(@.status=='AUTORISEE')].count").value(1))
                .andExpect(jsonPath("$.totals[?(@.status=='REFUSEE')].amount").value(4000))
                .andExpect(jsonPath("$.totals[?(@.status=='ANNULEE')].count").value(1))
                .andExpect(jsonPath("$.totals[?(@.status=='REMBOURSEE')].count").value(0))
                .andExpect(jsonPath("$.totals[?(@.status=='EN_ATTENTE')].amount").value(0))
                .andExpect(jsonPath("$.refundedAmount").value(250))
                .andExpect(jsonPath("$.netAmount").value(1000))
                .andExpect(jsonPath("$.generatedAt").exists());

        statement(LocalDate.parse(day).minusDays(1).toString(), "application/json")
                .andExpect(jsonPath("$.totals[?(@.status=='CAPTUREE')].count").value(0))
                .andExpect(jsonPath("$.refundedAmount").value(0))
                .andExpect(jsonPath("$.netAmount").value(0));
    }

    @Test
    void the_csv_export_has_one_line_per_payment_with_a_masked_pan() throws Exception {
        UUID captured = dayOfActivity();
        String csv = statement(today(captured), "text/csv")
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")))
                .andReturn().getResponse().getContentAsString();

        String[] lines = csv.split("\n");
        assertThat(lines[0]).isEqualTo("transactionId;createdAt;status;amount;refundedAmount;maskedPan");
        assertThat(lines).hasSize(5);
        assertThat(csv).contains(captured + ";").contains(";CAPTUREE;1250;250;").contains(";REFUSEE;4000;0;");
        assertThat(csv).doesNotContainPattern("\\d{13,19}");
    }

    @Test
    void an_admin_names_the_merchant_and_a_merchant_only_sees_its_own() throws Exception {
        String day = today(dayOfActivity());
        mvc.perform(get("/api/acquirer/statements/daily").param("date", day).with(TestJwt.admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(get("/api/acquirer/statements/daily").param("date", day)
                        .param("merchantId", merchant.getMerchantId()).with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundedAmount").value(250));

        // Un autre commerçant qui passe merchantId : ignoré, il voit son propre relevé (vide)
        String firstMerchant = merchant.getMerchantId();
        resetSwitchAndMerchant();
        mvc.perform(get("/api/acquirer/statements/daily").param("date", day)
                        .param("merchantId", "ignored").with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merchantId").value(merchant.getMerchantId()))
                .andExpect(jsonPath("$.totals[?(@.status=='CAPTUREE')].count").value(0));
        assertThat(merchant.getMerchantId()).isNotEqualTo(firstMerchant);
        mvc.perform(get("/api/acquirer/statements/daily").param("date", day)
                        .with(TestJwt.merchant(UUID.randomUUID())))
                .andExpect(status().isForbidden());
    }

    @Test
    void the_date_is_required_and_must_be_readable() throws Exception {
        mvc.perform(get("/api/acquirer/statements/daily").with(TestJwt.merchant(merchantUser)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        statement("12/12/2026", "application/json")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }
}
