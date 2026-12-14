package com.cartati.acquirer.switching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.web.client.RestClient;

import com.cartati.acquirer.config.AcquirerProperties;
import com.cartati.acquirer.domain.Channel;
import com.cartati.acquirer.dto.CardData;
import com.cartati.commons.security.ServiceTokenInterceptor;
import org.springframework.cloud.client.loadbalancer.DeferringLoadBalancerInterceptor;

/** Classement des échecs réseau, sans Spring : un switch qui n'écoute pas n'a certainement rien reçu. */
class SwitchHttpClientTest {

    @Test
    void connection_refused_means_not_delivered() {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerBeanDefinition("restClientBuilder", BeanDefinitionBuilder
                .genericBeanDefinition(RestClient.Builder.class, RestClient::builder)
                .setScope("prototype").getBeanDefinition());
        AcquirerProperties properties = new AcquirerProperties("BANK_A", Duration.ofSeconds(2), Duration.ofSeconds(1),
                Duration.ofSeconds(1), "http://127.0.0.1:1");
        SwitchHttpClient client = new SwitchHttpClient(properties, beans.getBeanProvider(RestClient.Builder.class),
                beans.getBeanProvider(ServiceTokenInterceptor.class),
                beans.getBeanProvider(DeferringLoadBalancerInterceptor.class));
        UUID id = UUID.randomUUID();

        SwitchCallException e = catchThrowableOfType(() -> client.authorize(new SwitchAuthorizationRequest(id,
                "BANK_A", "M-1", "Boutique", "MA", 1250, "MAD", Channel.POS,
                new CardData("4532100000000015", 12, 2030, "123"), null, Instant.now())), SwitchCallException.class);

        assertThat(e.kind()).isEqualTo(SwitchCallException.Kind.NOT_DELIVERED);
        assertThat(e.isSwitchFailure()).isTrue();
    }
}
