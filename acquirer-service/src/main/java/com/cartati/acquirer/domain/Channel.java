package com.cartati.acquirer.domain;

/** Canal du paiement : ECOMMERCE (boutique en ligne, OTP exigé par l'émetteur), POS (terminal), WALLET (QR). */
public enum Channel {
    ECOMMERCE, POS, WALLET
}
