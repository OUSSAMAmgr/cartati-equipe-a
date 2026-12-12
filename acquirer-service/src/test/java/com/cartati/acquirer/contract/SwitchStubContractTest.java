package com.cartati.acquirer.contract;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.cartati.acquirer.support.Contracts;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;

/**
 * Les stubs du switch utilisés en développement local ({@code infra/wiremock/switch-service}, image WireMock du
 * compose local) respectent {@code switch.yaml} épinglé : sinon l'équipe A développerait contre un faux switch
 * qui ne ressemble plus au vrai. Chaque mapping est servi au moins une fois (aucun stub non vérifié), avec le
 * même moteur de gabarits que le conteneur ({@code --global-response-templating}).
 */
class SwitchStubContractTest {

    private static final Path STUBS = Path.of("../infra/wiremock/switch-service");
    private static final OpenApiInteractionValidator SWITCH_SPEC = Contracts.validator("switch.yaml");

    private static WireMockServer stub;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    @BeforeAll
    static void start() {
        stub = new WireMockServer(options().dynamicPort().usingFilesUnderDirectory(STUBS.toString())
                .globalTemplating(true));
        stub.start();
    }

    @AfterAll
    static void stop() {
        stub.stop();
    }

    @Test
    void every_switch_stub_answers_as_the_contract_says() throws Exception {
        // 0005 répond en 12 s (timeout côté A) : lancé en premier, en parallèle des autres
        CompletableFuture<HttpResponse<String>> late = HTTP.sendAsync(authorize("4532100000000005"),
                HttpResponse.BodyHandlers.ofString());
        for (String pan : List.of("4532100000000015", "4532100000000002", "4532100000000003", "4532100000000006")) {
            send(authorize(pan));
        }
        UUID otpTx = UUID.randomUUID();
        send(authorize("4532100000000004", otpTx));
        send(post("/api/switch/authorizations/" + otpTx + "/otp", otpTx, "{\"otp\":\"123456\"}"));
        send(post("/api/switch/authorizations/" + otpTx + "/otp", otpTx, "{\"otp\":\"654321\"}"));
        UUID other = UUID.randomUUID();
        send(post("/api/switch/authorizations/" + other + "/cancel", other, null));
        send(post("/api/switch/refunds", other, "{\"refundId\":\"" + UUID.randomUUID() + "\",\"transactionId\":\""
                + other + "\",\"amount\":500}"));
        send(post("/api/switch/captures", other, "{\"transactionId\":\"" + other + "\",\"amount\":1250}"));
        send(HttpRequest.newBuilder(uri("/api/switch/transactions/" + other)).GET()
                .header("Accept", "application/json").build());
        assertThat(late.get().statusCode()).isEqualTo(200);

        List<ServeEvent> served = stub.getAllServeEvents();
        for (ServeEvent event : served) {
            String what = "stub « " + (event.getStubMapping() == null ? "aucun" : event.getStubMapping().getName())
                    + " » pour " + event.getRequest().getMethod() + " " + event.getRequest().getUrl();
            assertThat(event.getWasMatched()).as("%s : aucune correspondance", what).isTrue();
            Contracts.assertValid(what, SWITCH_SPEC.validate(Contracts.toRequest(event.getRequest()),
                    Contracts.toResponse(event.getResponse())));
        }

        Set<String> used = served.stream().map(e -> e.getStubMapping().getName()).collect(Collectors.toSet());
        Set<String> all = stub.getStubMappings().stream().map(StubMapping::getName).collect(Collectors.toSet());
        assertThat(used).as("chaque stub du switch doit être couvert par ce test").containsExactlyInAnyOrderElementsOf(all);
    }

    private static HttpRequest authorize(String pan) {
        return authorize(pan, UUID.randomUUID());
    }

    /** Demande telle que l'acquéreur l'envoie (validée elle aussi contre switch.yaml). */
    private static HttpRequest authorize(String pan, UUID tx) {
        String body = "{\"transactionId\":\"" + tx + "\",\"acquirerId\":\"BANK_A\",\"merchantId\":\"M-STUBTEST01\","
                + "\"merchantName\":\"Boutique\",\"merchantCountry\":\"MA\",\"amount\":1250,\"currency\":\"MAD\","
                + "\"channel\":\"ECOMMERCE\",\"card\":{\"pan\":\"" + pan + "\",\"expiryMonth\":12,"
                + "\"expiryYear\":2030,\"cvv\":\"123\"},\"requestedAt\":\"2026-12-12T10:00:00Z\"}";
        return HttpRequest.newBuilder(uri("/api/switch/authorizations"))
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .header("X-Transaction-Id", tx.toString()).header("Idempotency-Key", tx.toString())
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static HttpRequest post(String path, UUID tx, String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).header("Accept", "application/json")
                .header("X-Transaction-Id", tx.toString());
        if (body == null) {
            return builder.POST(HttpRequest.BodyPublishers.noBody()).build();
        }
        return builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static void send(HttpRequest request) throws Exception {
        HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static URI uri(String path) {
        return URI.create(stub.baseUrl() + path);
    }
}
