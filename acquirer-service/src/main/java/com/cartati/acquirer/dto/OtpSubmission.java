package com.cartati.acquirer.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** OTP saisi par le porteur (contrat : OtpSubmission). Jamais journalisé : {@link #toString()} le masque. */
public record OtpSubmission(@NotNull @Pattern(regexp = "^[0-9]{6}$") String otp) {

    @Override
    public String toString() {
        return "OtpSubmission[otp=***]";
    }
}
