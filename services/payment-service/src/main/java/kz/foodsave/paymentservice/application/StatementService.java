package kz.foodsave.paymentservice.application;

import kz.foodsave.paymentservice.domain.LedgerEntry;
import kz.foodsave.shared.export.Exports;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Выписка по операциям партнёра за период (screen 41) → CSV/PDF. */
@Service
public class StatementService {

    private final LedgerService ledger;
    private static final DateTimeFormatter TS = DateTimeFormatter.ISO_INSTANT;

    public StatementService(LedgerService ledger) {
        this.ledger = ledger;
    }

    public enum Type { FULL, PAYOUTS, COMMISSIONS }

    @Transactional(readOnly = true)
    public Exports.Tabular build(UUID partnerId, Instant from, Instant to, Type type) {
        List<LedgerEntry> all = ledger.entriesOf(partnerId);
        List<List<String>> rows = new ArrayList<>();
        BigDecimal credit = BigDecimal.ZERO, debit = BigDecimal.ZERO;
        for (LedgerEntry e : all) {
            if (e.getCreatedAt().isBefore(from) || e.getCreatedAt().isAfter(to)) continue;
            if (!matchesType(type, e)) continue;
            boolean isCredit = e.getDirection() == LedgerEntry.Direction.CREDIT;
            if (isCredit) credit = credit.add(e.getAmount()); else debit = debit.add(e.getAmount());
            rows.add(List.of(
                    TS.format(e.getCreatedAt()),
                    e.getEntryType().name(),
                    isCredit ? "+" : "-",
                    e.getAmount().toPlainString(),
                    e.getRelatedOrderId() == null ? "" : e.getRelatedOrderId().toString()
            ));
        }
        // итоговая строка
        rows.add(List.of("TOTAL", "", "", "credit=" + credit + " debit=" + debit + " net=" + credit.subtract(debit), ""));

        String filename = "statement_" + partnerId + "_" + type.name().toLowerCase();
        return new Exports.Tabular("Выписка по операциям",
                filename,
                List.of("Дата", "Тип", "Направление", "Сумма", "Заказ"),
                rows);
    }

    private boolean matchesType(Type type, LedgerEntry e) {
        return switch (type) {
            case FULL -> true;
            case PAYOUTS -> e.getEntryType() == LedgerEntry.Type.PAYOUT_DEBIT;
            case COMMISSIONS -> e.getEntryType() == LedgerEntry.Type.FEE
                    || e.getEntryType() == LedgerEntry.Type.ORDER_CREDIT;
        };
    }
}
