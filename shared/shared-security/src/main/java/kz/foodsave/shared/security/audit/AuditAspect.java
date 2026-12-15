package kz.foodsave.shared.security.audit;

import kz.foodsave.shared.security.SecurityUtils;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

import java.lang.reflect.Parameter;

/** Пишет аудит для @Audited методов: actor из JWT, action/resource из аннотации, success по исходу. */
@Aspect
@Component
public class AuditAspect {

    private static final Logger log = LoggerFactory.getLogger(AuditAspect.class);
    private final AuditSink sink;

    public AuditAspect(ObjectProvider<AuditSink> provider) {
        this.sink = provider.getIfAvailable(NoOpAuditSink::new);
    }

    @Around("@annotation(audited)")
    public Object around(ProceedingJoinPoint pjp, Audited audited) throws Throwable {
        String actor = SecurityUtils.currentKeycloakId().orElse(null);
        String role = SecurityUtils.hasRole("SUPER_ADMIN") ? "SUPER_ADMIN" : "ADMIN";
        String resourceId = resolveResourceId(pjp, audited.resourceIdArg());
        try {
            Object result = pjp.proceed();
            safeRecord(new AuditSink.AuditEntry(actor, role, audited.action(),
                    audited.resourceType(), resourceId, true, null));
            return result;
        } catch (Throwable t) {
            safeRecord(new AuditSink.AuditEntry(actor, role, audited.action(),
                    audited.resourceType(), resourceId, false, t.getMessage()));
            throw t;
        }
    }

    private void safeRecord(AuditSink.AuditEntry e) {
        AuditMarker.mark();
        try { sink.record(e); } catch (Exception ex) { log.warn("audit record failed: {}", ex.getMessage()); }
    }

    private String resolveResourceId(ProceedingJoinPoint pjp, String argName) {
        MethodSignature sig = (MethodSignature) pjp.getSignature();
        Parameter[] params = sig.getMethod().getParameters();
        Object[] args = pjp.getArgs();
        for (int i = 0; i < params.length; i++) {
            if (params[i].getName().equals(argName) && args[i] != null) {
                return args[i].toString();
            }
        }
        return null;
    }

    @Configuration
    public static class DefaultSinkConfig {
        @Bean
        @org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean(AuditSink.class)
        public AuditSink noOpAuditSink() {
            return new NoOpAuditSink();
        }
    }
}
