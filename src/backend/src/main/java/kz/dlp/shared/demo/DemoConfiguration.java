package kz.dlp.shared.demo;

import jakarta.servlet.DispatcherType;
import kz.dlp.shared.security.ApiSecurity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

/**
 * The {@code /dev/clock} endpoints of the {@code demo} profile (contract, "Demo mode").
 *
 * <p>They are reached only through {@link DevConnector}, only from this machine and only with the demo token. The demo filter
 * chain takes every request of that connector and allows nothing but {@code /api/v1/dev/**}. On the main port
 * {@code /dev} falls to the deny-by-default chain and gets the same 401 as without the demo profile, so the public
 * tunnel cannot tell whether the demo profile is on.
 *
 * <p>Startup fails if {@code DL_DEMO_TOKEN} is missing or shorter than 32 characters, if the dev address is not
 * allowed or if the dev port is taken.
 */
@Configuration(proxyBeanMethods = false)
@Profile("demo")
class DemoConfiguration {

    @Bean
    DevConnector devConnector(@Value("${dl.demo.dev-port:8081}") int port,
            @Value("${dl.demo.dev-address:127.0.0.1}") String address) {
        return new DevConnector(port, address);
    }

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> devConnectorCustomizer(DevConnector dev) {
        return factory -> factory.addAdditionalConnectors(dev.connector());
    }

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    SecurityFilterChain devFilterChain(HttpSecurity http, ApiSecurity api, DevConnector dev,
            @Value("${dl.demo.token:}") String token) throws Exception {
        return api.defaults(http)
                .securityMatcher(dev::receives)
                .addFilterBefore(new DemoTokenFilter(new DemoToken(token)), AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/v1/dev/**").hasRole(DemoTokenFilter.ROLE)
                        .anyRequest().denyAll())
                .build();
    }
}
