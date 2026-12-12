package com.cartati.acquirer.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Contenu du QR du portefeuille mobile (contrat : WalletData). Paiement WALLET : token-service, lot L15. */
public record WalletData(
        @NotNull @Pattern(regexp = "^[0-9]{16}$") String token,
        @NotNull @Size(min = 16, max = 128) String cryptogram,
        @NotNull @Positive Long atc
) {

    @Override
    public String toString() {
        return "WalletData[token=***, cryptogram=***, atc=" + atc + "]";
    }
}
