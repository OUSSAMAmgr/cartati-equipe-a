package com.cartati.acquirer.service;

import java.time.Clock;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import com.cartati.acquirer.config.AcquirerProperties;
import com.cartati.acquirer.domain.Merchant;
import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.domain.PendingReason;
import com.cartati.acquirer.dto.PaymentRequest;
import com.cartati.acquirer.dto.PaymentResponse;
import com.cartati.acquirer.exception.BankUnavailableException;
import com.cartati.acquirer.exception.InvalidCardException;
import com.cartati.acquirer.exception.OtpNotExpectedException;
import com.cartati.acquirer.exception.UnknownBinException;
import com.cartati.acquirer.mapper.PaymentMapper;
import com.cartati.acquirer.switching.ResilientSwitchGateway;
import com.cartati.acquirer.switching.SwitchAuthorizationRequest;
import com.cartati.acquirer.switching.SwitchOutcome;
import com.cartati.commons.card.Luhn;
import com.cartati.commons.transaction.IllegalTransitionException;
import com.cartati.commons.transaction.TransactionStatus;

/**
 * Paiement de bout en bout côté acquéreur : EN_ATTENTE (idempotent) → switch (résilient, 10 s) → décision.
 * <p>
 * Volontairement SANS {@code @Transactional} : une transaction ouverte pendant l'appel au switch (jusqu'à 10 s)
 * tiendrait une connexion du pool ; chaque écriture est sa propre transaction courte (PaymentStore, un autre
 * bean : pas d'auto-invocation).
 * <p>
 * Statut selon l'issue : réponse du switch → sa décision (AUTORISEE / REFUSEE / EN_ATTENTE) ; pas de réponse à
 * temps ou réponse ambiguë → EN_ATTENTE ISSUER_TIMEOUT (jamais AUTORISEE) ; demande certainement non reçue →
 * REFUSEE BANQUE_INDISPONIBLE ; BIN inconnu → 422, rien n'est gardé.
 */
@Service
public class PaymentService {

    static final String UNKNOWN_BIN = "BIN_INCONNU";
    static final String OTP_NOT_EXPECTED = "OTP_NON_ATTENDU";

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final MerchantService merchants;
    private final PaymentIntake intake;
    private final PaymentStore store;
    private final ResilientSwitchGateway gateway;
    private final AcquirerProperties properties;
    private final Clock clock;

    public PaymentService(MerchantService merchants, PaymentIntake intake, PaymentStore store,
                          ResilientSwitchGateway gateway, AcquirerProperties properties, Clock clock) {
        this.merchants = merchants;
        this.intake = intake;
        this.store = store;
        this.gateway = gateway;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Réponse du POST /payments.
     *
     * @param httpStatus 201 (décision ou OTP à saisir) ou 202 (pas de réponse définitive)
     * @param replayed   vrai si c'est la réponse stockée d'une requête déjà reçue
     */
    public record Result(PaymentResponse body, int httpStatus, boolean replayed) {
    }

    public Result create(PaymentRequest request) {
        return authorize(request, merchants.requireAccessible(request.merchantId(), false));
    }

    /**
     * Paiement pour un commerçant déjà établi par l'appelant : JWT MERCHANT ({@link #create}) ou session de
     * paiement de la boutique ({@code CheckoutService}, commerçant et montant figés par la session).
     */
    public Result authorize(PaymentRequest request, Merchant merchant) {
        if (request.card() != null && !Luhn.isValid(request.card().pan())) {
            throw new InvalidCardException();
        }
        PaymentIntake.Intake opened = intake.open(request);
        if (!opened.fresh()) {
            return replay(opened.payment());
        }
        Payment payment = opened.payment();
        SwitchAuthorizationRequest forward = new SwitchAuthorizationRequest(payment.getTransactionId(),
                properties.acquirerId(), merchant.getMerchantId(), merchant.getName(), merchant.getCountry(),
                payment.getAmount(), payment.getCurrency(), payment.getChannel(), request.card(), request.wallet(),
                clock.instant());
        long start = System.nanoTime();
        SwitchOutcome outcome = gateway.authorize(forward);
        long latencyMs = elapsedMs(start);
        Payment recorded;
        try {
            recorded = recordAuthorization(payment.getTransactionId(), outcome, latencyMs);
        } catch (IllegalTransitionException | OptimisticLockingFailureException concurrent) {
            // L'événement payment.status du switch est arrivé avant sa réponse HTTP et a déjà enregistré la
            // décision (et la réponse à rejouer) : on renvoie celle-ci
            log.info("Décision déjà apprise par l'événement du switch");
            recorded = store.get(payment.getTransactionId());
        }
        log.info("Paiement {} {} ({}) : {} {} en {} ms", recorded.getChannel(), recorded.getAmount(),
                recorded.getMaskedPan(), recorded.getStatus(), reasonOf(recorded), latencyMs);
        return new Result(store.storedResponse(recorded), recorded.getResponseHttpStatus(), false);
    }

    /**
     * OTP saisi par le porteur, relayé au switch. Décision déjà prise : l'état courant est renvoyé, le switch
     * n'est pas rappelé. Switch injoignable : 503, l'état ne change pas (l'OTP peut être ressaisi).
     */
    public PaymentResponse submitOtp(UUID transactionId, String otp) {
        Payment payment = store.get(transactionId);
        merchants.requireAccessible(payment.getMerchantId(), false);
        return submitOtp(payment, otp);
    }

    /** OTP d'un paiement dont l'accès a déjà été vérifié (commerçant ou jeton de session). */
    public PaymentResponse submitOtp(Payment payment, String otp) {
        UUID transactionId = payment.getTransactionId();
        if (payment.getStatus() != TransactionStatus.EN_ATTENTE) {
            return PaymentMapper.toResponse(payment);
        }
        if (!payment.isAwaitingOtp()) {
            throw new OtpNotExpectedException();
        }
        long start = System.nanoTime();
        SwitchOutcome outcome = gateway.submitOtp(transactionId, otp);
        Long latencyMs = elapsedMs(start);
        try {
            Payment recorded = switch (outcome) {
                case SwitchOutcome.Decided decided -> store.recordDecision(transactionId, decided.decision(), latencyMs, false);
                case SwitchOutcome.TimedOut timedOut -> store.recordSwitchTimeout(transactionId, latencyMs, false);
                case SwitchOutcome.Unavailable unavailable -> throw new BankUnavailableException();
                case SwitchOutcome.Rejected rejected -> throw otpRejection(rejected);
            };
            log.info("OTP du paiement : {} {}", recorded.getStatus(), reasonOf(recorded));
            return PaymentMapper.toResponse(recorded);
        } catch (IllegalTransitionException | OptimisticLockingFailureException concurrent) {
            // Une requête concurrente (même OTP soumis deux fois) a déjà enregistré la décision : on la renvoie
            return PaymentMapper.toResponse(store.get(transactionId));
        }
    }

    /**
     * Statut d'un paiement (écran « en attente »). EN_ATTENTE après un timeout : le journal du switch est relu ;
     * seule une décision explicite qui s'y trouve change le statut. Switch muet, injoignable ou ignorant la
     * transaction : le paiement reste EN_ATTENTE, jamais AUTORISEE par défaut.
     */
    public PaymentResponse get(UUID transactionId) {
        Payment payment = store.get(transactionId);
        merchants.requireAccessible(payment.getMerchantId(), true);
        PaymentResponse current = refresh(payment);
        return current.withHistory(store.historyOf(transactionId).stream().map(PaymentMapper::toResponse).toList());
    }

    /** Statut d'un paiement dont l'accès a déjà été vérifié, relu dans le journal du switch si besoin. */
    public PaymentResponse refresh(Payment payment) {
        UUID transactionId = payment.getTransactionId();
        if (!payment.isAwaitingSwitchDecision()) {
            return PaymentMapper.toResponse(payment);
        }
        SwitchOutcome outcome = gateway.transaction(transactionId);
        if (!(outcome instanceof SwitchOutcome.Decided decided)
                || decided.decision().pendingReason() == PendingReason.ISSUER_TIMEOUT) {
            log.info("Paiement toujours sans décision du switch ({})", outcome.getClass().getSimpleName());
            return PaymentMapper.toResponse(payment);
        }
        try {
            Payment recorded = store.recordDecision(transactionId, decided.decision(), null, false);
            log.info("Décision relue dans le journal du switch : {} {}", recorded.getStatus(), reasonOf(recorded));
            return PaymentMapper.toResponse(recorded);
        } catch (IllegalTransitionException | OptimisticLockingFailureException concurrent) {
            // Décision enregistrée entre-temps par une autre requête : on la renvoie
            return PaymentMapper.toResponse(store.get(transactionId));
        }
    }

    private Result replay(Payment payment) {
        if (payment.hasStoredResponse()) {
            log.info("Paiement déjà reçu : réponse stockée rejouée ({})", payment.getResponseHttpStatus());
            return new Result(store.storedResponse(payment), payment.getResponseHttpStatus(), true);
        }
        // Premier envoi encore en cours d'autorisation : état courant (EN_ATTENTE), jamais un second appel au switch
        log.info("Paiement déjà en cours de traitement : état courant renvoyé");
        return new Result(PaymentMapper.toResponse(payment), 202, true);
    }

    private Payment recordAuthorization(UUID transactionId, SwitchOutcome outcome, long latencyMs) {
        return switch (outcome) {
            case SwitchOutcome.Decided decided -> store.recordDecision(transactionId, decided.decision(), latencyMs, true);
            case SwitchOutcome.TimedOut timedOut -> store.recordSwitchTimeout(transactionId, latencyMs, true);
            case SwitchOutcome.Unavailable unavailable -> store.recordSwitchUnavailable(transactionId, latencyMs);
            case SwitchOutcome.Rejected rejected -> recordRejection(transactionId, rejected, latencyMs);
        };
    }

    private Payment recordRejection(UUID transactionId, SwitchOutcome.Rejected rejected, long latencyMs) {
        if (UNKNOWN_BIN.equals(rejected.code())) {
            // Le switch n'a rien journalisé : on ne garde rien non plus, le même transactionId reste utilisable
            store.discard(transactionId);
            throw new UnknownBinException();
        }
        // 409 (IDEMPOTENCY_CONFLICT : le switch connaît ce transactionId pour une autre demande) ou autre 4xx
        // inattendu : le switch a peut-être une décision ; surtout pas de refus sec → EN_ATTENTE, statut relu
        log.error("Demande rejetée par le switch ({} {}) : paiement laissé EN_ATTENTE", rejected.httpStatus(), rejected.code());
        return store.recordSwitchTimeout(transactionId, latencyMs, true);
    }

    private static RuntimeException otpRejection(SwitchOutcome.Rejected rejected) {
        if (OTP_NOT_EXPECTED.equals(rejected.code()) || rejected.httpStatus() == 409 || rejected.httpStatus() == 404) {
            return new OtpNotExpectedException();
        }
        log.error("OTP rejeté par le switch ({} {})", rejected.httpStatus(), rejected.code());
        return new BankUnavailableException();
    }

    private static Object reasonOf(Payment payment) {
        return payment.getRefusalCode() != null ? payment.getRefusalCode()
                : payment.getPendingReason() != null ? payment.getPendingReason() : "";
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
