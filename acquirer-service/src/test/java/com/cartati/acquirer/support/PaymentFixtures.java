package com.cartati.acquirer.support;

import java.util.UUID;

import com.cartati.acquirer.domain.Channel;
import com.cartati.acquirer.dto.CardData;
import com.cartati.acquirer.dto.PaymentRequest;

/** Demandes de test. BIN 453210 = banque C. */
public final class PaymentFixtures {

    /** PAN valide (Luhn) de la banque C. */
    public static final String VALID_PAN = "4532100000000015";
    /** Même BIN, clé de Luhn fausse (faute de frappe). */
    public static final String LUHN_INVALID_PAN = "4532100000000010";
    public static final String CVV = "123";

    private PaymentFixtures() {
    }

    public static PaymentRequest request(UUID transactionId, String merchantId, long amount) {
        return request(transactionId, merchantId, amount, VALID_PAN, Channel.POS);
    }

    public static PaymentRequest request(UUID transactionId, String merchantId, long amount, String pan, Channel channel) {
        return new PaymentRequest(transactionId, merchantId, amount, "MAD", channel,
                new CardData(pan, 12, 2030, CVV), null, "CMD-1");
    }
}
