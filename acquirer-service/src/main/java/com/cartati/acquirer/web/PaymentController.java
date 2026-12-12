package com.cartati.acquirer.web;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cartati.acquirer.dto.OtpSubmission;
import com.cartati.acquirer.dto.PaymentRequest;
import com.cartati.acquirer.dto.PaymentResponse;
import com.cartati.acquirer.service.PaymentService;
import com.cartati.commons.web.TransactionContext;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Paiements du commerçant (front de la boutique, terminal). Un refus métier n'est pas une erreur HTTP :
 * 201 avec {@code status: REFUSEE}. Pas de réponse du switch à temps : 202 EN_ATTENTE. Doublon : la réponse
 * stockée est rejouée avec {@code Idempotent-Replayed: true}.
 */
@RestController
@RequestMapping("/api/acquirer/payments")
@Tag(name = "payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping
    @PreAuthorize("hasRole('MERCHANT')")
    @Operation(summary = "Payer par carte (idempotent sur transactionId = Idempotency-Key)")
    public ResponseEntity<PaymentResponse> create(
            @RequestHeader(value = TransactionIds.IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestHeader(value = TransactionContext.HEADER, required = false) String transactionIdHeader,
            @Valid @RequestBody PaymentRequest request) {
        UUID transactionId = request.transactionId();
        TransactionIds.requireIdempotencyKey(idempotencyKey, transactionId);
        TransactionIds.requireSame(transactionIdHeader, TransactionContext.HEADER, transactionId);
        try (TransactionContext.Scope ignored = TransactionContext.open(transactionId)) {
            PaymentService.Result result = paymentService.create(request);
            return TransactionIds.respond(result.httpStatus(), result.body(), result.replayed(), transactionId);
        }
    }

    @GetMapping("/{transactionId}")
    @PreAuthorize("hasAnyRole('MERCHANT', 'ADMIN')")
    @Operation(summary = "Statut d'un paiement (écran « en attente ») ; jamais AUTORISEE par défaut")
    public ResponseEntity<PaymentResponse> get(@PathVariable UUID transactionId) {
        try (TransactionContext.Scope ignored = TransactionContext.open(transactionId)) {
            return TransactionIds.respond(200, paymentService.get(transactionId), false, transactionId);
        }
    }

    @PostMapping("/{transactionId}/otp")
    @PreAuthorize("hasRole('MERCHANT')")
    @Operation(summary = "Saisir l'OTP reçu par SMS (paiement en ligne)")
    public ResponseEntity<PaymentResponse> submitOtp(@PathVariable UUID transactionId,
                                                     @Valid @RequestBody OtpSubmission submission) {
        try (TransactionContext.Scope ignored = TransactionContext.open(transactionId)) {
            return TransactionIds.respond(200, paymentService.submitOtp(transactionId, submission.otp()), false,
                    transactionId);
        }
    }
}
