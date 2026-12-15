package kz.foodsave.supportservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.order.OrderServiceGrpc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.TimeUnit;

@Configuration
public class OrderClient {

    @Value("${foodsave.grpc.client.order:localhost:9087}")
    private String orderTarget;

    private ManagedChannel channel;

    @Bean
    public OrderServiceGrpc.OrderServiceBlockingStub orderStub() {
        this.channel = ManagedChannelBuilder.forTarget(orderTarget).usePlaintext().build();
        return OrderServiceGrpc.newBlockingStub(channel);
    }

    @PreDestroy
    void shutdown() {
        if (channel != null) {
            try {
                channel.shutdown().awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
