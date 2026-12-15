package kz.foodsave.authservice.infrastructure;

import kz.foodsave.authservice.application.SmsSender;
import kz.foodsave.authservice.config.AuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.Map;

@Component
@Profile("!local")
public class MobizonSmsSender implements SmsSender {

    private static final Logger log = LoggerFactory.getLogger(MobizonSmsSender.class);

    private final WebClient webClient;
    private final AuthProperties props;

    public MobizonSmsSender(AuthProperties props) {
        this.props = props;
        this.webClient = WebClient.builder().baseUrl(props.mobizon().apiUrl()).build();
    }

    @Override
    public void send(String phone, String text) {
        try {
            webClient.post()
                    .uri(uri -> uri.path("/service/message/sendsmsmessage")
                            .queryParam("apiKey", props.mobizon().apiKey())
                            .queryParam("recipient", phone.replaceAll("\\D", ""))
                            .queryParam("text", text)
                            .build())
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block();
        } catch (Exception e) {
            log.error("Mobizon SMS send failed for phone {}: {}", phone, e.getMessage());
            throw new RuntimeException("SMS provider unavailable", e);
        }
    }
}
