package kz.foodsave.shared.grpc.server;

import io.grpc.BindableService;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.protobuf.services.HealthStatusManager;
import io.grpc.protobuf.services.ProtoReflectionService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import java.util.List;
import java.util.concurrent.TimeUnit;

public class GrpcServerRunner {

    private static final Logger log = LoggerFactory.getLogger(GrpcServerRunner.class);

    private final GrpcServerProperties props;
    private final List<BindableService> services;
    private Server server;

    public GrpcServerRunner(GrpcServerProperties props, List<BindableService> services) {
        this.props = props;
        this.services = services;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!props.isEnabled() || services.isEmpty()) {
            log.info("gRPC server skipped (enabled={}, services={})", props.isEnabled(), services.size());
            return;
        }
        ServerBuilder<?> builder = ServerBuilder.forPort(props.getPort());
        services.forEach(builder::addService);
        builder.addService(new HealthStatusManager().getHealthService());
        builder.addService(ProtoReflectionService.newInstance());
        try {
            server = builder.build().start();
            log.info("gRPC server started on port {} with {} services", props.getPort(), services.size());
        } catch (Exception e) {
            log.error("Failed to start gRPC server on port {}", props.getPort(), e);
            throw new RuntimeException(e);
        }
    }

    @PreDestroy
    public void stop() {
        if (server != null) {
            log.info("Stopping gRPC server");
            try {
                server.shutdown().awaitTermination(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                server.shutdownNow();
            }
        }
    }
}
