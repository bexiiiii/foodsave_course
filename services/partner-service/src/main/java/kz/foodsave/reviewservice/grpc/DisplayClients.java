package kz.foodsave.reviewservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.box.BoxServiceGrpc;
import kz.foodsave.proto.user.UserServiceGrpc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Соседние сервисы, из которых берутся подписи для карточки отзыва:
 * название бокса и имя покупателя. Ни то ни другое не является частью
 * отзыва как факта, поэтому недоступность этих сервисов не должна мешать
 * ни оставить отзыв, ни показать список — вызовы обёрнуты в try/catch
 * на стороне сервиса.
 */
@Configuration
public class DisplayClients {

    private final List<ManagedChannel> channels = new ArrayList<>();

    @Bean
    public BoxServiceGrpc.BoxServiceBlockingStub boxStub(
            @Value("${foodsave.grpc.client.box:localhost:9084}") String target) {
        return BoxServiceGrpc.newBlockingStub(channel(target));
    }

    @Bean
    public UserServiceGrpc.UserServiceBlockingStub userStub(
            @Value("${foodsave.grpc.client.user:localhost:9082}") String target) {
        return UserServiceGrpc.newBlockingStub(channel(target));
    }

    private ManagedChannel channel(String target) {
        ManagedChannel ch = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        channels.add(ch);
        return ch;
    }

    @PreDestroy
    void shutdown() {
        for (ManagedChannel ch : channels) {
            try { ch.shutdown().awaitTermination(5, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }
}
