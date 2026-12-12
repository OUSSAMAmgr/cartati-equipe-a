package com.cartati.acquirer.switching;

/** Corps de {@code POST /api/switch/authorizations/{id}/otp}. L'OTP n'est jamais journalisé. */
public record SwitchOtpRequest(String otp) {

    @Override
    public String toString() {
        return "SwitchOtpRequest[otp=***]";
    }
}
