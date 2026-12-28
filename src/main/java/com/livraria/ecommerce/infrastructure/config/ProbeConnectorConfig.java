package com.livraria.ecommerce.infrastructure.config;

import org.apache.catalina.connector.Connector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Porta própria para as sondas do Kubernetes. Na porta principal, com o limite de conexões atingido, a sonda ficaria na
 * fila junto com os clientes e o Kubernetes reiniciaria uma API que só está cheia.
 */
@Configuration
@ConditionalOnProperty("app.probe-port")
public class ProbeConnectorConfig {

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> probeConnector(@Value("${app.probe-port}") int port) {
        return factory -> {
            Connector connector = new Connector();
            connector.setPort(port);
            connector.setProperty("maxConnections", "20");
            connector.setProperty("maxThreads", "4");
            connector.setProperty("minSpareThreads", "1");
            factory.addAdditionalConnectors(connector);
        };
    }
}
