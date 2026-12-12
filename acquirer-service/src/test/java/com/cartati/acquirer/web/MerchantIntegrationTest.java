package com.cartati.acquirer.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cartati.acquirer.PostgresIntegrationTest;
import com.cartati.acquirer.support.TestJwt;

class MerchantIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    private MockMvc mvc;

    private ResultActions create(UUID userId, String name) throws Exception {
        return mvc.perform(post("/api/acquirer/merchants").with(TestJwt.admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + userId + "\",\"name\":\"" + name + "\",\"country\":\"MA\",\"categoryCode\":\"5411\"}"));
    }

    @Test
    void admin_creates_a_merchant_and_its_user_reads_it() throws Exception {
        UUID userId = UUID.randomUUID();
        create(userId, "Épicerie Atlas")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.merchantId").value(org.hamcrest.Matchers.matchesPattern("^M-[A-Z2-9]{10}$")))
                .andExpect(jsonPath("$.userId").value(userId.toString()))
                .andExpect(jsonPath("$.createdAt").exists());

        mvc.perform(get("/api/acquirer/merchants/me").with(TestJwt.merchant(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Épicerie Atlas"))
                .andExpect(jsonPath("$.country").value("MA"));
    }

    @Test
    void a_user_has_only_one_merchant() throws Exception {
        UUID userId = UUID.randomUUID();
        create(userId, "Premier").andExpect(status().isCreated());
        create(userId, "Second")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("COMMERCANT_EXISTANT"));
    }

    @Test
    void concurrent_creations_for_one_user_create_a_single_merchant() throws Exception {
        UUID userId = UUID.randomUUID();
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return create(userId, "Course").andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : results) {
            statuses.add(f.get());
        }
        pool.shutdown();
        assertThat(statuses).containsOnly(201, 409);
        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
    }

    @Test
    void only_admin_creates_merchants() throws Exception {
        mvc.perform(post("/api/acquirer/merchants").with(TestJwt.merchant(UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + UUID.randomUUID() + "\",\"name\":\"X\",\"country\":\"MA\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void numeric_user_id_and_bad_country_are_rejected() throws Exception {
        mvc.perform(post("/api/acquirer/merchants").with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":42,\"name\":\"X\",\"country\":\"MA\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        mvc.perform(post("/api/acquirer/merchants").with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + UUID.randomUUID() + "\",\"name\":\"X\",\"country\":\"ma\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void merchant_user_without_merchant_gets_404() throws Exception {
        mvc.perform(get("/api/acquirer/merchants/me").with(TestJwt.merchant(UUID.randomUUID())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMERCANT_INCONNU"));
    }
}
