package com.cartati.acquirer.switching;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import com.cartati.acquirer.config.AcquirerProperties;
import com.cartati.acquirer.domain.SwitchDecision;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;

/**
 * Appel du switch protégé (instances Resilience4j nommées {@code switch}) :
 * <pre>
 * Bulkhead ─► CircuitBreaker ─► TimeLimiter (10 s) ─► RestClient (connexion 1 s, lecture 10 s)
 * </pre>
 * Le TimeLimiter est la borne dure du budget A→B, quel que soit l'endroit où l'appel bloque (jeton, DNS,
 * lecture) : au-delà, le paiement reste EN_ATTENTE, jamais AUTORISEE. Pas de Retry sur l'autorisation : dans un
 * budget de 10 s, rejouer ne ferait que retarder la réponse ; l'incertitude est levée par la lecture du statut
 * (GET) puis par le reversal (lot L10).
 */
@Component
public class ResilientSwitchGateway {

    public static final String INSTANCE = "switch";
    private static final Logger log = LoggerFactory.getLogger(ResilientSwitchGateway.class);

    private final SwitchHttpClient client;
    private final CircuitBreakerRegistry circuitBreakers;
    private final BulkheadRegistry bulkheads;
    private final TimeLimiter decisionLimiter;
    private final TimeLimiter statusLimiter;
    private final ExecutorService executor;

    public ResilientSwitchGateway(SwitchHttpClient client, CircuitBreakerRegistry circuitBreakers,
                                  BulkheadRegistry bulkheads, AcquirerProperties properties,
                                  @Qualifier("switchCallExecutor") ExecutorService executor) {
        this.client = client;
        this.circuitBreakers = circuitBreakers;
        this.bulkheads = bulkheads;
        this.decisionLimiter = limiter("switch-decision", properties.switchTimeout());
        this.statusLimiter = limiter("switch-status", properties.switchStatusTimeout());
        this.executor = executor;
    }

    private static TimeLimiter limiter(String name, Duration timeout) {
        return TimeLimiter.of(name, TimeLimiterConfig.custom().timeoutDuration(timeout).cancelRunningFuture(true).build());
    }

    public SwitchOutcome authorize(SwitchAuthorizationRequest request) {
        return execute(decisionLimiter, () -> client.authorize(request), SwitchAuthorizationResponse::toDecision);
    }

    public SwitchOutcome submitOtp(UUID transactionId, String otp) {
        return execute(decisionLimiter, () -> client.submitOtp(transactionId, otp), SwitchAuthorizationResponse::toDecision);
    }

    /** Lecture du journal du switch (idempotente). */
    public SwitchOutcome transaction(UUID transactionId) {
        return execute(statusLimiter, () -> client.transaction(transactionId), SwitchTransactionView::toDecision);
    }

    /** Capture (idempotente de bout en bout). */
    public SwitchReply<SwitchTransactionView> capture(SwitchCaptureRequest request) {
        return reply(() -> client.capture(request));
    }

    /** Remboursement (idempotent de bout en bout sur le refundId). */
    public SwitchReply<SwitchRefundResponse> refund(SwitchRefundRequest request) {
        return reply(() -> client.refund(request));
    }

    /** Annulation d'un paiement autorisé (idempotente de bout en bout). */
    public SwitchReply<SwitchTransactionView> cancel(UUID transactionId) {
        return reply(() -> client.cancel(transactionId));
    }

    /** État du circuit vers le switch (tests, supervision). */
    public CircuitBreaker.State circuitState() {
        return circuitBreakers.circuitBreaker(INSTANCE).getState();
    }

    private <T> SwitchOutcome execute(TimeLimiter timeLimiter, Callable<T> call, Function<T, SwitchDecision> toDecision) {
        try {
            return new SwitchOutcome.Decided(toDecision.apply(guarded(timeLimiter, call).call()));
        } catch (Exception e) {
            SwitchOutcome outcome = classify(unwrap(e));
            log.warn("Switch : {} (circuit {})", outcome, circuitState());
            return outcome;
        }
    }

    private <T> SwitchReply<T> reply(Callable<T> call) {
        try {
            return new SwitchReply.Success<>(guarded(decisionLimiter, call).call());
        } catch (Exception e) {
            SwitchReply<T> reply = switch (classify(unwrap(e))) {
                case SwitchOutcome.TimedOut t -> new SwitchReply.TimedOut<>(t.reason());
                case SwitchOutcome.Unavailable u -> new SwitchReply.Unavailable<>(u.reason());
                case SwitchOutcome.Rejected r -> new SwitchReply.Rejected<>(r.httpStatus(), r.code());
                case SwitchOutcome.Decided d -> throw new IllegalStateException("issue impossible : " + d);
            };
            log.warn("Switch : {} (circuit {})", reply, circuitState());
            return reply;
        }
    }

    /** Bulkhead ─► CircuitBreaker ─► TimeLimiter ─► appel, dans le MDC de la requête. */
    private <T> Callable<T> guarded(TimeLimiter timeLimiter, Callable<T> call) {
        CircuitBreaker circuitBreaker = circuitBreakers.circuitBreaker(INSTANCE);
        Bulkhead bulkhead = bulkheads.bulkhead(INSTANCE);
        Callable<T> inContext = withCallerMdc(call);
        Callable<T> timed = TimeLimiter.decorateFutureSupplier(timeLimiter, () -> executor.submit(inContext));
        return Bulkhead.decorateCallable(bulkhead, CircuitBreaker.decorateCallable(circuitBreaker, timed));
    }

    private static SwitchOutcome classify(Throwable e) {
        if (e instanceof CallNotPermittedException) {
            return new SwitchOutcome.Unavailable("circuit ouvert");
        }
        if (e instanceof BulkheadFullException) {
            return new SwitchOutcome.Unavailable("trop d'appels simultanés (bulkhead plein)");
        }
        if (e instanceof TimeoutException) {
            return new SwitchOutcome.TimedOut("pas de réponse dans le budget");
        }
        if (e instanceof SwitchCallException call) {
            return switch (call.kind()) {
                case NOT_DELIVERED -> new SwitchOutcome.Unavailable(call.getMessage());
                case AMBIGUOUS -> new SwitchOutcome.TimedOut(call.getMessage());
                case REJECTED -> new SwitchOutcome.Rejected(call.httpStatus(), call.code());
            };
        }
        // Réponse incohérente (IllegalArgumentException de toDecision), interruption, erreur inattendue :
        // on ne sait pas ce que le switch a fait, donc ambigu (jamais AUTORISEE)
        return new SwitchOutcome.TimedOut("issue inconnue : " + e.getClass().getSimpleName());
    }

    private static Throwable unwrap(Throwable e) {
        Throwable t = e;
        while (t instanceof ExecutionException && t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    /** Le thread de l'appel reprend le MDC de la requête (transactionId dans chaque ligne de log). */
    private static <T> Callable<T> withCallerMdc(Callable<T> call) {
        Map<String, String> context = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            if (context != null) {
                MDC.setContextMap(context);
            }
            try {
                return call.call();
            } finally {
                if (previous == null) {
                    MDC.clear();
                } else {
                    MDC.setContextMap(previous);
                }
            }
        };
    }
}
