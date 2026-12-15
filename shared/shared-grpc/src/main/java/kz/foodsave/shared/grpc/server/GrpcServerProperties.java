package kz.foodsave.shared.grpc.server;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "foodsave.grpc.server")
public class GrpcServerProperties {
    private boolean enabled = true;
    private int port = 9090;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public int getPort() { return port; }
    public void setPort(int port) { this.port = port; }
}
