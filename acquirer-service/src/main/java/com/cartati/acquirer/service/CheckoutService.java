package com.cartati.acquirer.service;

import java.time.Clock;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cartati.acquirer.domain.Channel;
import com.cartati.acquirer.domain.CheckoutSession;
import com.cartati.acquirer.domain.Merchant;
import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.dto.CheckoutPayRequest;
import com.cartati.acquirer.dto.CheckoutSessionRequest;
import com.cartati.acquirer.dto.CheckoutSessionResponse;
import com.cartati.acquirer.dto.PaymentRequest;
import com.cartati.acquirer.dto.PaymentResponse;
import com.cartati.acquirer.exception.CheckoutSessionExpiredException;
import com.cartati.acquirer.exception.CheckoutSessionNotFoundException;
import com.cartati.acquirer.exception.InvalidCheckoutTokenException;
import com.cartati.acquirer.exception.InvalidMerchantKeyException;
import com.cartati.acquirer.exception.MerchantNotFoundException;
import com.cartati.acquirer.exception.OtpNotExpectedException;
import com.cartati.acquirer.exception.UnauthenticatedException;
import com.cartati.acquirer.repository.CheckoutSessionRepository;
import com.cartati.acquirer.repository.MerchantRepository;
import com.cartati.commons.security.CartatiPrincipal;
import com.cartati.commons.security.CartatiRoles;
import com.cartati.commons.web.TransactionContext;

/**
 * Sessions de paiement de la boutique publique (CFL-80). Le commerçant ouvre la session (clé publiable ou JWT
 * MERCHANT) ; le client paie avec le seul jeton de session. Le paiement lui-même est celui de
 * {@link PaymentService} (mêmes règles : EN_ATTENTE avant le switch, idempotence par transactionId, jamais
 * AUTORISEE par défaut) : le {@code transactionId} de la session rend un double clic idempotent sans en-tête.
 * <p>
 * Pas de {@code @Transactional} sur le paiement : la transaction tiendrait une connexion pendant l'appel au
 * switch (jusqu'à 10 s). Seule l'ouverture de session écrit, dans sa propre transaction courte.
 */
@Service
public class CheckoutService {

    private static final Logger log = LoggerFactory.getLogger(CheckoutService.class);

    private final CheckoutSessionRepository sessions;
    private final MerchantRepository merchants;
    private final PaymentService payments;
    private final PaymentStore store;
    private final Clock clock;

    public CheckoutService(CheckoutSessionRepository sessions, MerchantRepository merchants, PaymentService payments,
                           PaymentStore store, Clock clock) {
        this.sessions = sessions;
        this.merchants = merchants;
        this.payments = payments;
        this.store = store;
        this.clock = clock;
    }

    @Transactional
    public CheckoutSessionResponse open(String merchantKey, CheckoutSessionRequest request) {
        Merchant merchant = resolveMerchant(merchantKey);
        CheckoutSession.Opened opened = CheckoutSession.open(merchant, request.amount(), request.currencyOrDefault(),
                request.orderReference(), clock.instant());
        CheckoutSession session = sessions.save(opened.session());
        try (TransactionContext.Scope ignored = TransactionContext.open(session.getTransactionId())) {
            log.info("Session de paiement {} ouverte : commerçant {}, {} centimes", session.getSessionId(),
                    merchant.getMerchantId(), session.getAmount());
        }
        return toResponse(session, merchant, opened.token(), null);
    }

    /** La session et son paiement (statut relu dans le journal du switch s'il attend une décision). */
    public CheckoutSessionResponse get(UUID sessionId, String token) {
        CheckoutSession session = authenticate(sessionId, token);
        if (!session.isConsultable(clock.instant())) {
            throw new CheckoutSessionNotFoundException();
        }
        try (TransactionContext.Scope ignored = TransactionContext.open(session.getTransactionId())) {
            PaymentResponse payment = store.find(session.getTransactionId()).map(payments::refresh).orElse(null);
            return toResponse(session, merchantOf(session), null, payment);
        }
    }

    /** Paiement par carte de la session : commerçant, montant et référence viennent de la session, pas du client. */
    public PaymentService.Result pay(UUID sessionId, String token, CheckoutPayRequest request) {
        CheckoutSession session = authenticate(sessionId, token);
        try (TransactionContext.Scope ignored = TransactionContext.open(session.getTransactionId())) {
            // Déjà payée : on laisse PaymentService rejouer la réponse stockée, même après l'expiration
            if (store.find(session.getTransactionId()).isEmpty() && !session.isOpenForPayment(clock.instant())) {
                throw new CheckoutSessionExpiredException();
            }
            Merchant merchant = merchantOf(session);
            PaymentRequest payment = new PaymentRequest(session.getTransactionId(), merchant.getMerchantId(),
                    session.getAmount(), session.getCurrency(), Channel.ECOMMERCE, request.card(), null,
                    session.getOrderReference());
            return payments.authorize(payment, merchant);
        }
    }

    public PaymentResponse submitOtp(UUID sessionId, String token, String otp) {
        CheckoutSession session = authenticate(sessionId, token);
        try (TransactionContext.Scope ignored = TransactionContext.open(session.getTransactionId())) {
            Payment payment = store.find(session.getTransactionId()).orElseThrow(OtpNotExpectedException::new);
            return payments.submitOtp(payment, otp);
        }
    }

    private CheckoutSession authenticate(UUID sessionId, String token) {
        CheckoutSession session = sessions.findById(sessionId).orElseThrow(CheckoutSessionNotFoundException::new);
        if (!session.acceptsToken(token)) {
            log.warn("Jeton de session de paiement refusé pour la session {}", sessionId);
            throw new InvalidCheckoutTokenException();
        }
        return session;
    }

    /** Clé publiable si elle est fournie, sinon le commerçant de l'utilisateur MERCHANT connecté. */
    private Merchant resolveMerchant(String merchantKey) {
        if (merchantKey != null && !merchantKey.isBlank()) {
            return merchants.findByPublishableKey(merchantKey.trim()).orElseThrow(InvalidMerchantKeyException::new);
        }
        CartatiPrincipal principal = CartatiPrincipal.current()
                .filter(p -> p.hasRole(CartatiRoles.MERCHANT))
                .orElseThrow(UnauthenticatedException::new);
        UUID userId = principal.userId().orElseThrow(UnauthenticatedException::new);
        return merchants.findByUserId(userId).orElseThrow(MerchantNotFoundException::new);
    }

    private Merchant merchantOf(CheckoutSession session) {
        return merchants.findById(session.getMerchantId()).orElseThrow(MerchantNotFoundException::new);
    }

    private static CheckoutSessionResponse toResponse(CheckoutSession session, Merchant merchant, String token,
                                                      PaymentResponse payment) {
        return new CheckoutSessionResponse(session.getSessionId(), session.getTransactionId(),
                merchant.getMerchantId(), merchant.getName(), session.getAmount(), session.getCurrency(),
                session.getOrderReference(), token, session.getExpiresAt(), session.getCreatedAt(), payment);
    }
}
