package com.cartati.acquirer.web;

import java.time.Instant;
import java.util.List;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cartati.acquirer.dto.CaptureRequest;
import com.cartati.acquirer.dto.OtpSubmission;
import com.cartati.acquirer.dto.PaymentPageResponse;
import com.cartati.acquirer.dto.PaymentRequest;
import com.cartati.acquirer.dto.PaymentResponse;
import com.cartati.acquirer.dto.RefundRequest;
import com.cartati.acquirer.dto.RefundResponse;
import com.cartati.acquirer.service.PaymentOperations;
import com.cartati.acquirer.service.PaymentSearch;
import com.cartati.acquirer.service.PaymentService;
import com.cartati.acquirer.service.RefundService;
import com.cartati.commons.transaction.TransactionStatus;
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
    private final PaymentOperations operations;
    private final RefundService refunds;
    private final PaymentSearch search;

    public PaymentController(PaymentService paymentService, PaymentOperations operations, RefundService refunds,
                             PaymentSearch search) {
        this.paymentService = paymentService;
        this.operations = operations;
        this.refunds = refunds;
        this.search = search;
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

    @GetMapping
    @PreAuthorize("hasAnyRole('MERCHANT', 'ADMIN', 'AGENT')")
    @Operation(summary = "Paiements du commerçant (espace commerçant), filtrables, du plus récent au plus ancien")
    public PaymentPageResponse list(@RequestParam(required = false) String merchantId,
                                    @RequestParam(required = false) TransactionStatus status,
                                    @RequestParam(required = false) Instant from,
                                    @RequestParam(required = false) Instant to,
                                    @RequestParam(required = false) Long minAmount,
                                    @RequestParam(required = false) Long maxAmount,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size) {
        return search.search(new PaymentSearch.Criteria(merchantId, status, from, to, minAmount, maxAmount), page, size);
    }

    @GetMapping("/{transactionId}")
    @PreAuthorize("hasAnyRole('MERCHANT', 'ADMIN', 'AGENT')")
    @Operation(summary = "Statut d'un paiement et historique de ses statuts ; jamais AUTORISEE par défaut")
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

    @PostMapping("/{transactionId}/cancel")
    @PreAuthorize("hasRole('MERCHANT')")
    @Operation(summary = "Annuler un paiement autorisé non capturé (provision libérée ; idempotent)")
    public ResponseEntity<PaymentResponse> cancel(@PathVariable UUID transactionId) {
        try (TransactionContext.Scope ignored = TransactionContext.open(transactionId)) {
            return TransactionIds.respond(200, operations.cancel(transactionId), false, transactionId);
        }
    }

    @PostMapping("/{transactionId}/capture")
    @PreAuthorize("hasRole('MERCHANT')")
    @Operation(summary = "Capturer un paiement autorisé (totalité par défaut ; idempotent)")
    public ResponseEntity<PaymentResponse> capture(@PathVariable UUID transactionId,
                                                   @Valid @RequestBody(required = false) CaptureRequest request) {
        try (TransactionContext.Scope ignored = TransactionContext.open(transactionId)) {
            return TransactionIds.respond(200, operations.capture(transactionId,
                    request == null ? null : request.amount()), false, transactionId);
        }
    }

    @PostMapping("/{transactionId}/refunds")
    @PreAuthorize("hasRole('MERCHANT')")
    @Operation(summary = "Rembourser tout ou partie d'un paiement capturé (Idempotency-Key = refundId)")
    public ResponseEntity<RefundResponse> refund(
            @PathVariable UUID transactionId,
            @RequestHeader(value = TransactionIds.IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @Valid @RequestBody RefundRequest request) {
        TransactionIds.requireIdempotencyKey(idempotencyKey, request.refundId());
        try (TransactionContext.Scope ignored = TransactionContext.open(transactionId)) {
            RefundService.Result result = refunds.refund(transactionId, request);
            return TransactionIds.respond(201, result.body(), result.replayed(), transactionId);
        }
    }

    @GetMapping("/{transactionId}/refunds")
    @PreAuthorize("hasAnyRole('MERCHANT', 'ADMIN')")
    @Operation(summary = "Remboursements d'un paiement, du plus ancien au plus récent")
    public List<RefundResponse> refunds(@PathVariable UUID transactionId) {
        try (TransactionContext.Scope ignored = TransactionContext.open(transactionId)) {
            return refunds.list(transactionId);
        }
    }
}
