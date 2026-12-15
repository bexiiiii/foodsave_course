package kz.foodsave.paymentservice.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Целостность леджера партнёров (миграция v1.8.0): записи связаны цепочкой sha256-хешей,
 * UPDATE/DELETE/TRUNCATE запрещены в базе. Здесь — регулярные контрольные точки головы цепочки
 * и проверка, которую видит админка.
 */
@Service
public class LedgerIntegrityService {

    private static final Logger log = LoggerFactory.getLogger(LedgerIntegrityService.class);

    private final JdbcTemplate jdbc;

    public LedgerIntegrityService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Итог проверки. brokenSeq/reason пустые — цепочка цела. */
    public record Integrity(boolean ok, long entries, Long brokenSeq, String reason,
                            Long headSeq, String headHash, Instant lastCheckpointAt, long checkpoints,
                            Instant checkedAt) {}

    public Integrity verify() {
        Integrity r = jdbc.queryForObject(
                "select v.checked, v.broken_seq, v.reason, v.head_seq, v.head_hash, "
                        + "(select max(created_at) from payments.ledger_checkpoints) as last_cp, "
                        + "(select count(*) from payments.ledger_checkpoints) as cps "
                        + "from payments.ledger_verify() v",
                (rs, i) -> {
                    long broken = rs.getLong("broken_seq");
                    Long brokenSeq = rs.wasNull() ? null : broken;
                    long head = rs.getLong("head_seq");
                    Long headSeq = rs.wasNull() ? null : head;
                    java.sql.Timestamp cp = rs.getTimestamp("last_cp");
                    return new Integrity(brokenSeq == null, rs.getLong("checked"), brokenSeq, rs.getString("reason"),
                            headSeq, rs.getString("head_hash"), cp == null ? null : cp.toInstant(),
                            rs.getLong("cps"), Instant.now());
                });
        if (r != null && !r.ok()) log.error("LEDGER INTEGRITY BROKEN at seq {}: {}", r.brokenSeq(), r.reason());
        return r;
    }

    /** Раз в час фиксируем голову цепочки: так видно и удаление последних записей. */
    @Scheduled(fixedDelayString = "${foodsave.payment.ledger.checkpoint-interval:1h}", initialDelayString = "2m")
    public void checkpoint() {
        try {
            jdbc.execute("select payments.ledger_checkpoint()");
        } catch (RuntimeException e) {
            log.warn("ledger checkpoint failed: {}", e.getMessage());
        }
    }
}
