package com.cartati.acquirer.web;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cartati.acquirer.dto.CheckoutPayRequest;
import com.cartati.acquirer.dto.CheckoutSessionRequest;
import com.cartati.acquirer.dto.CheckoutSessionResponse;
import com.cartati.acquirer.dto.OtpSubmission;
import com.cartati.acquirer.dto.PaymentResponse;
import com.cartati.acquirer.service.CheckoutService;
import com.cartati.acquirer.service.PaymentService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Boutique publique (CFL-80) : route ouverte sans JWT (gateway et {@code cartati.security.public-paths}),
 * authentifiée ici par la clé publiable du commerçant puis par le jeton de la session.
 */
@RestController
@RequestMapping("/api/acquirer/checkout/sessions")
@Tag(name = "checkout")
public class CheckoutController {

    static final String MERCHANT_KEY = "X-Merchant-Key";
    static final String CHECKOUT_TOKEN = "X-Checkout-Token";

    private final CheckoutService checkout;

    public CheckoutController(CheckoutService checkout) {
        this.checkout = checkout;
    }

    @PostMapping
    @Operation(summary = "Ouvrir une session de paiement (clé publiable ou JWT MERCHANT)")
    public ResponseEntity<CheckoutSessionResponse> open(
            @RequestHeader(value = MERCHANT_KEY, required = false) String merchantKey,
            @Valid @RequestBody CheckoutSessionRequest request) {
        // Le jeton de session n'apparaît que dans cette réponse : jamais en cache
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(checkout.open(merchantKey, request));
    }

    @GetMapping("/{sessionId}")
    @Operation(summary = "Session et paiement associé (écran « en attente »)")
    public CheckoutSessionResponse get(@PathVariable UUID sessionId,
                                       @RequestHeader(value = CHECKOUT_TOKEN, required = false) String token) {
        return checkout.get(sessionId, token);
    }

    @PostMapping("/{sessionId}/pay")
    @Operation(summary = "Payer la session par carte (idempotent sur le transactionId de la session)")
    public ResponseEntity<PaymentResponse> pay(@PathVariable UUID sessionId,
                                               @RequestHeader(value = CHECKOUT_TOKEN, required = false) String token,
                                               @Valid @RequestBody CheckoutPayRequest request) {
        PaymentService.Result result = checkout.pay(sessionId, token, request);
        return TransactionIds.respond(result.httpStatus(), result.body(), result.replayed(),
                result.body().transactionId());
    }

    @PostMapping("/{sessionId}/otp")
    @Operation(summary = "Saisir l'OTP du paiement de la session")
    public PaymentResponse submitOtp(@PathVariable UUID sessionId,
                                     @RequestHeader(value = CHECKOUT_TOKEN, required = false) String token,
                                     @Valid @RequestBody OtpSubmission submission) {
        return checkout.submitOtp(sessionId, token, submission.otp());
    }
}
