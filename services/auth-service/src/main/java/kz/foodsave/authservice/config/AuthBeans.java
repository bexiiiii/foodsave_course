package kz.foodsave.authservice.config;

import org.keycloak.OAuth2Constants;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.KeycloakBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
@EnableConfigurationProperties(AuthProperties.class)
public class AuthBeans {

    @Bean
    public Keycloak keycloakAdmin(AuthProperties props) {
        return KeycloakBuilder.builder()
                .serverUrl(props.keycloak().serverUrl())
                .realm(props.keycloak().realm())
                .grantType(OAuth2Constants.CLIENT_CREDENTIALS)
                .clientId(props.keycloak().adminClientId())
                .clientSecret(props.keycloak().adminClientSecret())
                .build();
    }

    @Bean
    public WebClient keycloakWebClient(AuthProperties props) {
        return WebClient.builder()
                .baseUrl(props.keycloak().serverUrl())
                .build();
    }
}
