package kz.foodsave.userservice.application;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class FoodsaveIdGenerator {

    private final EntityManager em;

    public FoodsaveIdGenerator(EntityManager em) {
        this.em = em;
    }

    /** Atomically grabs the next value from PostgreSQL sequence and formats it. */
    @Transactional
    public String next() {
        Object next = em.createNativeQuery("SELECT nextval('users.foodsave_id_seq')")
                .getSingleResult();
        long n = ((Number) next).longValue();
        return String.format("FS-KZ-%06d", n);
    }
}
