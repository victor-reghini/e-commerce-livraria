package com.livraria.ecommerce.infrastructure.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Porta própria para as sondas do Kubernetes")
class ProbeConnectorConfigTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(ProbeConnectorConfig.class);

    @Test
    @SuppressWarnings("unchecked")
    void opensTheProbePortWhenConfigured() {
        context.withPropertyValues("app.probe-port=8081").run(ctx -> {
            TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory();
            ctx.getBean(WebServerFactoryCustomizer.class).customize(factory);
            assertThat(factory.getAdditionalConnectors()).singleElement()
                    .satisfies(connector -> assertThat(connector.getPort()).isEqualTo(8081));
        });
    }

    @Test
    void opensNothingByDefault() {
        context.run(ctx -> assertThat(ctx).doesNotHaveBean(WebServerFactoryCustomizer.class));
    }
}
