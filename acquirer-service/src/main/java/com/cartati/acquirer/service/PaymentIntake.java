package com.cartati.acquirer.service;

import java.time.Clock;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.dto.PaymentRequest;
import com.cartati.acquirer.exception.IdempotencyConflictException;
import com.cartati.commons.card.PanMasker;

/**
 * Entrée d'un paiement, idempotente : un transactionId déjà vu n'est JAMAIS renvoyé au switch.
 * <ol>
 *   <li>Déjà connu : même demande → paiement existant (réponse à rejouer) ; autre demande → 409 IDEMPOTENCY_CONFLICT.</li>
 *   <li>Sinon : inscription EN_ATTENTE, validée avant l'appel au switch.</li>
 *   <li>Deux requêtes (double clic, deux répliques) insèrent en même temps : la clé primaire n'en laisse passer
 *       qu'une ; l'autre relit le paiement gagnant. Pas de verrou Java (il ne vaudrait que dans une JVM).</li>
 * </ol>
 * Pas de {@code @Transactional} ici : chaque appel au store est sa propre transaction courte, et l'échec de
 * l'insertion n'emporte pas la relecture.
 */
@Component
public class PaymentIntake {

    private final PaymentStore store;
    private final Clock clock;

    public PaymentIntake(PaymentStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** Le paiement et son origine : {@code fresh} = à envoyer au switch, sinon réponse à rejouer. */
    public record Intake(Payment payment, boolean fresh) {
    }

    public Intake open(PaymentRequest request) {
        String maskedPan = request.card() == null ? null : PanMasker.mask(request.card().pan());
        String requestHash = RequestFingerprint.of(request, maskedPan);

        Optional<Payment> existing = store.find(request.transactionId());
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }
        Payment candidate = Payment.create(new Payment.Request(request.transactionId(), request.merchantId(),
                request.orderReference(), request.channel(), request.amount(), request.currencyOrDefault(),
                maskedPan), requestHash, clock.instant());
        try {
            return new Intake(store.insert(candidate), true);
        } catch (DataIntegrityViolationException race) {
            // Insertion concurrente du même transactionId : l'autre l'a emporté
            Payment winner = store.find(request.transactionId()).orElseThrow(() -> race);
            return replay(winner, requestHash);
        }
    }

    private static Intake replay(Payment payment, String requestHash) {
        if (!payment.isSameRequest(requestHash)) {
            throw new IdempotencyConflictException();
        }
        return new Intake(payment, false);
    }
}
