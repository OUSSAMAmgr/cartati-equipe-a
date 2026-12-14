package com.cartati.acquirer.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.util.Arrays;
import java.util.UUID;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** JWT de test (spring-security-test) : sujet + rôles, comme un jeton de user-service. */
public final class TestJwt {

    private TestJwt() {
    }

    public static RequestPostProcessor user(UUID subject, String... roles) {
        return jwt().jwt(j -> j.subject(subject.toString()))
                .authorities(Arrays.stream(roles).map(r -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + r)).toList());
    }

    public static RequestPostProcessor admin() {
        return user(UUID.randomUUID(), "ADMIN");
    }

    public static RequestPostProcessor merchant(UUID userId) {
        return user(userId, "MERCHANT");
    }
}
