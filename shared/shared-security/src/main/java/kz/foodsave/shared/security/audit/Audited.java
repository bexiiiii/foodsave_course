package kz.foodsave.shared.security.audit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Помечает admin-мутацию для записи в единый Audit Log. Аспект пишет actor/action/
 * resource/success/время через {@link AuditSink}. Если sink не предоставлен — no-op.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Audited {
    /** Действие, напр. "PARTNER_APPROVE", "PAYOUT_APPROVE". */
    String action();
    /** Тип объекта, напр. "PARTNER", "PAYOUT". */
    String resourceType() default "";
    /** Имя аргумента метода, содержащего id объекта (для resourceId). */
    String resourceIdArg() default "id";
}
