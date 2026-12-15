package kz.foodsave.shared.security.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Дефолт без шины: логирует, никуда не пишет. */
public class NoOpAuditSink implements AuditSink {
    private static final Logger log = LoggerFactory.getLogger(NoOpAuditSink.class);

    @Override
    public void record(AuditEntry e) {
        log.debug("audit (noop): {} {} {} by {}", e.action(), e.resourceType(), e.resourceId(), e.actorUserId());
    }
}
