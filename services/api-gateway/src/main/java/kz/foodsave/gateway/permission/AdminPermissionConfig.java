package kz.foodsave.gateway.permission;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

@Configuration
@EnableConfigurationProperties(AdminPermissionProperties.class)
public class AdminPermissionConfig {

    private static final Logger log = LoggerFactory.getLogger(AdminPermissionConfig.class);

    @Bean
    public AdminPermissionRules adminPermissionRules(AdminPermissionProperties props) {
        AdminPermissionRules rules = new AdminPermissionRules(props.rules());
        log.info("Admin permission table: {} rules, enabled={}", rules.size(), props.enabled());
        return rules;
    }

    @Bean
    public AdminPermissionSource adminPermissionSource(ReactiveStringRedisTemplate redis,
                                                       AdminPermissionProperties props) {
        return new AdminPlatformPermissionSource(redis, props);
    }

    @Bean
    public AdminPermissionFilter adminPermissionFilter(AdminPermissionRules rules, AdminPermissionSource source,
                                                       AdminPermissionProperties props) {
        return new AdminPermissionFilter(rules, source, props.enabled());
    }
}
