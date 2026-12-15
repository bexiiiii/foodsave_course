package kz.foodsave.shared.grpc.server;

import io.grpc.BindableService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
@ConditionalOnClass(BindableService.class)
@ConditionalOnProperty(prefix = "foodsave.grpc.server", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(GrpcServerProperties.class)
public class GrpcServerAutoConfiguration {

    @Bean
    public GrpcServerRunner grpcServerRunner(GrpcServerProperties props,
                                             List<BindableService> services) {
        return new GrpcServerRunner(props, services);
    }
}
