package com.cartati.acquirer.switching;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.client.loadbalancer.DeferringLoadBalancerInterceptor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.cartati.acquirer.config.AcquirerProperties;
import com.cartati.commons.security.ServiceTokenInterceptor;
import com.cartati.commons.web.TransactionContext;

/**
 * Appels HTTP synchrones vers le switch (contrat switch.yaml). Timeouts de connexion et de lecture sur chaque
 * appel ; jeton de service (client credentials) ; {@code X-Transaction-Id} et {@code Idempotency-Key} posés
 * explicitement (l'appel tourne dans un autre thread que la requête). Chaque échec est classé
 * ({@link SwitchCallException.Kind}) ; la résilience est ajoutée par {@link ResilientSwitchGateway}.
 */
@Component
public class SwitchHttpClient {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final String LB_SCHEME = "lb";
    private static final Logger log = LoggerFactory.getLogger(SwitchHttpClient.class);

    /** Autorisations et OTP (lecture jusqu'au budget de 10 s). */
    private final RestClient decisions;
    /** Lecture du journal (budget court : l'écran « en attente » interroge souvent). */
    private final RestClient status;

    public SwitchHttpClient(AcquirerProperties properties,
                            ObjectProvider<RestClient.Builder> builders,
                            ObjectProvider<ServiceTokenInterceptor> serviceToken,
                            ObjectProvider<DeferringLoadBalancerInterceptor> loadBalancer) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.switchConnectTimeout())
                .build();
        this.decisions = build(properties, http, properties.switchTimeout(), builders, serviceToken, loadBalancer);
        this.status = build(properties, http, properties.switchStatusTimeout(), builders, serviceToken, loadBalancer);
    }

    private static RestClient build(AcquirerProperties properties, HttpClient http, Duration readTimeout,
                                    ObjectProvider<RestClient.Builder> builders,
                                    ObjectProvider<ServiceTokenInterceptor> serviceToken,
                                    ObjectProvider<DeferringLoadBalancerInterceptor> loadBalancer) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(readTimeout);
        // Builder de Spring Boot (prototype) : convertisseurs Jackson stricts de cartati-commons
        RestClient.Builder builder = builders.getObject().requestFactory(factory);
        serviceToken.ifAvailable(builder::requestInterceptor);
        URI uri = URI.create(properties.switchUrl());
        if (LB_SCHEME.equals(uri.getScheme())) {
            // lb://switch-service : instance choisie dans Eureka par Spring Cloud LoadBalancer
            builder.requestInterceptor(loadBalancer.getObject()).baseUrl("http://" + uri.getAuthority());
        } else {
            builder.baseUrl(properties.switchUrl());
        }
        return builder.build();
    }

    /** {@code POST /api/switch/authorizations}. */
    public SwitchAuthorizationResponse authorize(SwitchAuthorizationRequest request) {
        UUID id = request.transactionId();
        return call(() -> decisions.post().uri("/api/switch/authorizations")
                .header(TransactionContext.HEADER, id.toString())
                .header(IDEMPOTENCY_KEY, id.toString())
                .body(request)
                .retrieve()
                .body(SwitchAuthorizationResponse.class), SwitchAuthorizationResponse::transactionId,
                r -> r.status() != null, id);
    }

    /** {@code POST /api/switch/authorizations/{id}/otp}. */
    public SwitchAuthorizationResponse submitOtp(UUID transactionId, String otp) {
        return call(() -> decisions.post().uri("/api/switch/authorizations/{id}/otp", transactionId)
                .header(TransactionContext.HEADER, transactionId.toString())
                .body(new SwitchOtpRequest(otp))
                .retrieve()
                .body(SwitchAuthorizationResponse.class), SwitchAuthorizationResponse::transactionId,
                r -> r.status() != null, transactionId);
    }

    /** {@code POST /api/switch/captures} (idempotent sur transactionId). */
    public SwitchTransactionView capture(SwitchCaptureRequest request) {
        UUID id = request.transactionId();
        return call(() -> decisions.post().uri("/api/switch/captures")
                .header(TransactionContext.HEADER, id.toString())
                .header(IDEMPOTENCY_KEY, id.toString())
                .body(request)
                .retrieve()
                .body(SwitchTransactionView.class), SwitchTransactionView::transactionId,
                r -> r.status() != null && r.capturedAmount() != null, id);
    }

    /** {@code POST /api/switch/refunds} (Idempotency-Key = refundId). */
    public SwitchRefundResponse refund(SwitchRefundRequest request) {
        UUID id = request.transactionId();
        return call(() -> decisions.post().uri("/api/switch/refunds")
                .header(TransactionContext.HEADER, id.toString())
                .header(IDEMPOTENCY_KEY, request.refundId().toString())
                .body(request)
                .retrieve()
                .body(SwitchRefundResponse.class), SwitchRefundResponse::transactionId,
                r -> request.refundId().equals(r.refundId()) && r.status() != null && r.refundedTotal() != null
                        && r.amount() != null, id);
    }

    /** {@code POST /api/switch/authorizations/{id}/cancel} (idempotent). */
    public SwitchTransactionView cancel(UUID transactionId) {
        return call(() -> decisions.post().uri("/api/switch/authorizations/{id}/cancel", transactionId)
                .header(TransactionContext.HEADER, transactionId.toString())
                .retrieve()
                .body(SwitchTransactionView.class), SwitchTransactionView::transactionId,
                r -> r.status() != null, transactionId);
    }

    /** {@code GET /api/switch/transactions/{id}}. */
    public SwitchTransactionView transaction(UUID transactionId) {
        return call(() -> status.get().uri("/api/switch/transactions/{id}", transactionId)
                .header(TransactionContext.HEADER, transactionId.toString())
                .retrieve()
                .body(SwitchTransactionView.class), SwitchTransactionView::transactionId,
                r -> r.status() != null, transactionId);
    }

    private static <T> T call(Supplier<T> exchange, Function<T, UUID> idOf,
                              Predicate<T> complete, UUID transactionId) {
        T response;
        try {
            response = exchange.get();
        } catch (RestClientResponseException e) {
            throw classify(e);
        } catch (ResourceAccessException e) {
            throw classify(e);
        } catch (RestClientException e) {
            // Réponse reçue mais illisible : le switch a peut-être décidé
            throw new SwitchCallException(SwitchCallException.Kind.AMBIGUOUS, 0, null, "Réponse illisible du switch", e);
        } catch (IllegalStateException e) {
            // Levée avant l'envoi (ex. aucune instance de switch-service dans Eureka, jeton de service indisponible)
            throw new SwitchCallException(SwitchCallException.Kind.NOT_DELIVERED, 0, null,
                    "Switch injoignable : " + e.getMessage(), e);
        }
        if (response == null || !transactionId.equals(idOf.apply(response)) || !complete.test(response)) {
            throw new SwitchCallException(SwitchCallException.Kind.AMBIGUOUS, 200, null, "Réponse incohérente du switch", null);
        }
        return response;
    }

    private static SwitchCallException classify(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        String code = problemCode(e);
        if (status >= 500) {
            // Le switch a pu journaliser la demande et appeler l'émetteur avant d'échouer : on ne sait pas
            return new SwitchCallException(SwitchCallException.Kind.AMBIGUOUS, status, code, "Switch en erreur " + status, e);
        }
        if (status == 400 || status == 401 || status == 403 || status == 429) {
            // Demande refusée à l'entrée du switch (validation, jeton, débit) : rien n'a été journalisé
            log.error("Demande refusée par le switch ({} {}) : à corriger côté acquéreur", status, code);
            return new SwitchCallException(SwitchCallException.Kind.NOT_DELIVERED, status, code,
                    "Switch : " + status + " " + code, e);
        }
        log.warn("Switch : refus {} {}", status, code);
        return new SwitchCallException(SwitchCallException.Kind.REJECTED, status, code, "Switch : " + status + " " + code, e);
    }

    private static SwitchCallException classify(ResourceAccessException e) {
        boolean notSent = hasCause(e, ConnectException.class) || hasCause(e, HttpConnectTimeoutException.class)
                || hasCause(e, UnknownHostException.class) || hasCause(e, NoRouteToHostException.class);
        SwitchCallException.Kind kind = notSent ? SwitchCallException.Kind.NOT_DELIVERED : SwitchCallException.Kind.AMBIGUOUS;
        return new SwitchCallException(kind, 0, null, "Switch : " + e.getMessage(), e);
    }

    private static String problemCode(RestClientResponseException e) {
        try {
            ProblemDetail problem = e.getResponseBodyAs(ProblemDetail.class);
            Object code = problem == null || problem.getProperties() == null ? null : problem.getProperties().get("code");
            return code == null ? null : code.toString();
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    private static boolean hasCause(Throwable e, Class<? extends Throwable> type) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }
}
