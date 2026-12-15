package kz.foodsave.paymentservice.application;

import kz.foodsave.paymentservice.domain.FinanceRepos.ReconEntryRepo;
import kz.foodsave.paymentservice.domain.FinanceRepos.ReconRunRepo;
import kz.foodsave.paymentservice.domain.Payment;
import kz.foodsave.paymentservice.domain.ReconEntry;
import kz.foodsave.paymentservice.domain.ReconciliationRun;
import kz.foodsave.paymentservice.domain.Repos;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Сверка платежей с отчётом провайдера (screen 90). */
@Service
@Transactional
public class ReconciliationService {

    private final ReconRunRepo runs;
    private final ReconEntryRepo entries;
    private final Repos.PaymentRepo payments;

    public ReconciliationService(ReconRunRepo runs, ReconEntryRepo entries, Repos.PaymentRepo payments) {
        this.runs = runs;
        this.entries = entries;
        this.payments = payments;
    }

    public record ProviderRow(String providerTxId, BigDecimal amount) {}

    public ReconciliationRun importReport(String provider, Instant from, Instant to,
                                          List<ProviderRow> rows, UUID by) {
        ReconciliationRun run = runs.save(new ReconciliationRun(provider, from, to, by));
        int matched = 0, unmatched = 0, needReview = 0;
        for (ProviderRow row : rows) {
            Payment p = payments.findByGatewayAndGatewayTransactionId(provider, row.providerTxId()).orElse(null);
            ReconEntry.Status st;
            UUID internalId = null;
            BigDecimal internalAmt = null;
            if (p == null) {
                st = ReconEntry.Status.UNMATCHED;
                unmatched++;
            } else {
                internalId = p.getId();
                internalAmt = p.getAmount();
                if (internalAmt.compareTo(row.amount()) == 0) {
                    st = ReconEntry.Status.MATCHED;
                    matched++;
                } else {
                    st = ReconEntry.Status.NEED_REVIEW;
                    needReview++;
                }
            }
            entries.save(new ReconEntry(run.getId(), internalId, row.providerTxId(),
                    internalAmt, row.amount(), st));
        }
        run.setCounters(rows.size(), matched, unmatched, 0, needReview);
        return run;
    }

    @Transactional(readOnly = true)
    public List<ReconciliationRun> listRuns(String provider) {
        return provider == null ? runs.findAll() : runs.findByProviderOrderByCreatedAtDesc(provider);
    }

    @Transactional(readOnly = true)
    public List<ReconEntry> entriesOf(UUID runId) {
        return entries.findByRunIdOrderByStatusAsc(runId);
    }

    public ReconEntry manualLink(UUID entryId, UUID internalTxId, UUID by) {
        ReconEntry e = entry(entryId);
        Payment p = payments.findById(internalTxId)
                .orElseThrow(() -> new NotFoundException("Payment", internalTxId.toString()));
        e.manualLink(p.getId(), p.getAmount(), by);
        return e;
    }

    public ReconEntry resolve(UUID entryId, String comment, UUID by) {
        ReconEntry e = entry(entryId);
        e.resolve(comment, by);
        return e;
    }

    private ReconEntry entry(UUID id) {
        return entries.findById(id).orElseThrow(() -> new NotFoundException("ReconEntry", id.toString()));
    }
}
