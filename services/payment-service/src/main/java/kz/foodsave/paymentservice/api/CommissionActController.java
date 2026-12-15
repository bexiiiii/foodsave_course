package kz.foodsave.paymentservice.api;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.paymentservice.api.PartnerCommissionController.SettlementMonth;
import kz.foodsave.paymentservice.api.PartnerCommissionController.SettlementsResponse;
import kz.foodsave.paymentservice.domain.LedgerEntry;
import kz.foodsave.paymentservice.domain.Payment;
import kz.foodsave.paymentservice.domain.Repos;
import kz.foodsave.paymentservice.grpc.PaymentGrpcClients;
import kz.foodsave.proto.partner.GetPartnerRequest;
import kz.foodsave.proto.partner.PartnerResponse;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.export.CsvWriter;
import kz.foodsave.shared.export.PdfBrand;
import kz.foodsave.shared.export.PdfPageFrame;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Акт сверки по комиссии за месяц (PDF или CSV): итоги месяца из помесячной
 * сверки и список операций человеческими словами — без идентификаторов и кодов.
 */
@RestController
@Tag(name = "Payments")
public class CommissionActController {

    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("LLLL yyyy", RU);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", RU);
    private static final DateTimeFormatter ROW_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy  HH:mm");

    private final PartnerCommissionController settlements;
    private final Repos.LedgerRepo ledger;
    private final Repos.PaymentRepo payments;
    private final PaymentGrpcClients grpc;

    public CommissionActController(PartnerCommissionController settlements, Repos.LedgerRepo ledger,
                                   Repos.PaymentRepo payments, PaymentGrpcClients grpc) {
        this.settlements = settlements;
        this.ledger = ledger;
        this.payments = payments;
        this.grpc = grpc;
    }

    /** Строка акта: продажа, отмена или оплата комиссии. */
    record Line(Instant at, String kind, BigDecimal orderAmount, BigDecimal commission, BigDecimal paid, boolean voided) {
        Line(Instant at, String kind, BigDecimal orderAmount, BigDecimal commission, BigDecimal paid) {
            this(at, kind, orderAmount, commission, paid, false);
        }
    }

    @Operation(summary = "Акт сверки по комиссии FoodSave за месяц (PDF/CSV)")
    @GetMapping("/api/v1/partners/me/commission/act")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER')")
    public ResponseEntity<byte[]> act(@RequestParam String month,
                                      @RequestParam(defaultValue = "pdf") String format) {
        UUID partnerId = SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
        return render(partnerId, month, format);
    }

    @Operation(summary = "Акт сверки заведения по комиссии за месяц (admin)")
    @GetMapping("/api/v1/admin/partners/{partnerId}/commission/act")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','FINANCE_MANAGER')")
    public ResponseEntity<byte[]> adminAct(@PathVariable UUID partnerId, @RequestParam String month,
                                           @RequestParam(defaultValue = "pdf") String format) {
        return render(partnerId, month, format);
    }

    @Operation(summary = "Помесячная сверка заведения по комиссии (admin)")
    @GetMapping("/api/v1/admin/partners/{partnerId}/commission/settlements")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','FINANCE_MANAGER')")
    public ResponseEntity<SettlementsResponse> adminSettlements(@PathVariable UUID partnerId) {
        return ResponseEntity.ok(settlements.settlementsOf(partnerId));
    }

    private ResponseEntity<byte[]> render(UUID partnerId, String month, String format) {
        YearMonth ym;
        try {
            ym = YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw new FoodSaveException("BAD_REQUEST", "Месяц в формате ГГГГ-ММ");
        }

        SettlementsResponse all = settlements.settlementsOf(partnerId);
        SettlementMonth row = all.months().stream().filter(m -> m.month().equals(ym.toString())).findFirst()
                .orElse(new SettlementMonth(ym.toString(), ym.plusMonths(1).atDay(all.dueDay()), ym.isBefore(YearMonth.now(ALMATY)),
                        0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "NOTHING_DUE"));
        List<Line> lines = linesOf(partnerId, ym);
        PartnerResponse partner = partnerOf(partnerId);

        boolean pdf = "pdf".equalsIgnoreCase(format);
        byte[] body = pdf ? pdf(ym, row, all.ratePercent(), lines, partner) : csv(ym, row, all.ratePercent(), lines, partner);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(pdf ? MediaType.APPLICATION_PDF : new MediaType("text", "csv"));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("FoodSave-akt-sverki-" + ym + (pdf ? ".pdf" : ".csv")).build());
        return ResponseEntity.ok().headers(headers).body(body);
    }

    private List<Line> linesOf(UUID partnerId, YearMonth ym) {
        Instant from = ym.atDay(1).atStartOfDay(ALMATY).toInstant();
        Instant to = ym.plusMonths(1).atDay(1).atStartOfDay(ALMATY).toInstant();
        List<LedgerEntry> entries = ledger.findByPartnerIdOrderByCreatedAtDesc(partnerId).stream()
                .filter(e -> !e.getCreatedAt().isBefore(from) && e.getCreatedAt().isBefore(to))
                .toList();

        // Сумма заказа — из платежа, связанного с FEE того же заказа.
        Map<UUID, UUID> paymentByOrder = new HashMap<>();
        for (LedgerEntry e : ledger.findByPartnerIdOrderByCreatedAtDesc(partnerId)) {
            if (e.getEntryType() == LedgerEntry.Type.FEE && e.getRelatedOrderId() != null && e.getRelatedPaymentId() != null) {
                paymentByOrder.put(e.getRelatedOrderId(), e.getRelatedPaymentId());
            }
        }
        Map<UUID, BigDecimal> amountByPayment = new HashMap<>();
        payments.findAllById(entries.stream().map(LedgerEntry::getRelatedOrderId).filter(Objects::nonNull)
                        .map(paymentByOrder::get).filter(Objects::nonNull).distinct().toList())
                .forEach((Payment p) -> amountByPayment.put(p.getId(), p.getAmount()));

        // Заказ, по которому в этом же месяце комиссию начислили и сняли целиком (не выдан,
        // отменён после «готов», возврат), — одна строка без комиссии, а не продажа плюс «отмена».
        Map<UUID, BigDecimal> feeInMonth = new HashMap<>();
        Map<UUID, BigDecimal> reversedInMonth = new HashMap<>();
        for (LedgerEntry e : entries) {
            if (e.getRelatedOrderId() == null) continue;
            if (e.getEntryType() == LedgerEntry.Type.FEE) feeInMonth.merge(e.getRelatedOrderId(), e.getAmount(), BigDecimal::add);
            if (e.getEntryType() == LedgerEntry.Type.ADJUSTMENT && e.getDirection() == LedgerEntry.Direction.CREDIT)
                reversedInMonth.merge(e.getRelatedOrderId(), e.getAmount(), BigDecimal::add);
        }
        java.util.Set<UUID> voided = new java.util.HashSet<>();
        feeInMonth.forEach((order, fee) -> {
            if (reversedInMonth.getOrDefault(order, BigDecimal.ZERO).compareTo(fee) >= 0) voided.add(order);
        });

        List<Line> lines = new ArrayList<>();
        for (LedgerEntry e : entries) {
            if (e.getRelatedOrderId() != null && voided.contains(e.getRelatedOrderId())) {
                if (e.getEntryType() == LedgerEntry.Type.FEE) {
                    BigDecimal amount = amountByPayment.get(paymentByOrder.get(e.getRelatedOrderId()));
                    lines.add(new Line(e.getCreatedAt(), "Не выдан — комиссии нет", amount, BigDecimal.ZERO, null, true));
                }
                continue;
            }
            BigDecimal orderAmount = e.getRelatedOrderId() == null ? null
                    : amountByPayment.get(paymentByOrder.get(e.getRelatedOrderId()));
            if (e.getEntryType() == LedgerEntry.Type.FEE) {
                // FEE без заказа — комиссия, начисленная снова по заказу, который всё-таки выдали.
                lines.add(new Line(e.getCreatedAt(), e.getRelatedOrderId() == null ? "Комиссия начислена повторно" : "Продажа",
                        orderAmount, e.getAmount(), null));
            } else if (e.getEntryType() == LedgerEntry.Type.ADJUSTMENT && e.getDirection() == LedgerEntry.Direction.CREDIT) {
                if (e.getRelatedOrderId() != null) {
                    lines.add(new Line(e.getCreatedAt(), "Комиссия снята",
                            orderAmount == null ? null : orderAmount.negate(), e.getAmount().negate(), null));
                } else {
                    lines.add(new Line(e.getCreatedAt(), "Оплата комиссии", null, null, e.getAmount()));
                }
            }
        }
        lines.sort(Comparator.comparing(Line::at));
        return lines;
    }

    private PartnerResponse partnerOf(UUID partnerId) {
        try {
            return grpc.partner().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getPartner(GetPartnerRequest.newBuilder().setId(partnerId.toString()).build());
        } catch (RuntimeException e) {
            // Название заведения — украшение шапки; без него акт всё равно нужен.
            return null;
        }
    }

    // ---------------------------------------------------------------- CSV

    private byte[] csv(YearMonth ym, SettlementMonth row, BigDecimal rate, List<Line> lines, PartnerResponse partner) {
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("Акт сверки по комиссии FoodSave", monthTitle(ym), "", "", ""));
        if (partner != null && !partner.getName().isBlank()) rows.add(List.of("Заведение", partner.getName(), "", "", ""));
        rows.add(List.of("Продажи через FoodSave", plain(row.sales()), "", "", ""));
        rows.add(List.of("Заказов", String.valueOf(row.orders()), "", "", ""));
        rows.add(List.of(rate == null ? "Комиссия FoodSave" : "Комиссия FoodSave " + percent(rate), plain(row.commission()), "", "", ""));
        rows.add(List.of("Оплачено", plain(row.paid()), "", "", ""));
        rows.add(List.of("К оплате до " + row.dueDate().format(DAY), plain(row.outstanding()), "", "", ""));
        rows.add(List.of("", "", "", "", ""));
        rows.add(List.of("Дата", "Операция", "Сумма заказа", "Комиссия", "Оплачено"));
        for (Line l : lines) {
            rows.add(List.of(l.at().atZone(ALMATY).format(ROW_TIME), l.kind(),
                    l.orderAmount() == null ? "" : plain(l.orderAmount()),
                    l.commission() == null ? "" : plain(l.commission()),
                    l.paid() == null ? "" : plain(l.paid())));
        }
        return CsvWriter.toBytes(rows.get(0), rows.subList(1, rows.size()));
    }

    // ---------------------------------------------------------------- PDF

    private byte[] pdf(YearMonth ym, SettlementMonth row, BigDecimal rate, List<Line> lines, PartnerResponse partner) {
        Document doc = new Document(PageSize.A4, 40, 40, 80, 48);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            writer.setPageEvent(new PdfPageFrame("Акт сверки"));
            doc.open();

            Paragraph title = new Paragraph("Акт сверки по комиссии", PdfBrand.bold(20, PdfBrand.INK));
            doc.add(title);
            Paragraph period = new Paragraph("за " + monthTitle(ym), PdfBrand.regular(12, PdfBrand.MUTED));
            period.setSpacingAfter(18);
            doc.add(period);

            doc.add(parties(partner));
            doc.add(summary(row, rate));
            doc.add(payable(row));

            Paragraph heading = new Paragraph("Операции за месяц", PdfBrand.bold(12, PdfBrand.INK));
            heading.setSpacingBefore(22);
            heading.setSpacingAfter(8);
            doc.add(heading);
            if (lines.isEmpty()) {
                doc.add(new Paragraph("За этот месяц операций не было.", PdfBrand.regular(10, PdfBrand.MUTED)));
            } else {
                doc.add(operations(lines));
            }

            doc.add(signatures(partner));
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("PDF render failed: " + e.getMessage(), e);
        }
    }

    private PdfPTable parties(PartnerResponse partner) {
        PdfPTable t = new PdfPTable(2);
        t.setWidthPercentage(100);
        t.setSpacingAfter(16);
        String name = partner == null || partner.getName().isBlank() ? "—" : partner.getName();
        String address = partner == null ? "" : partner.getAddress();
        t.addCell(party("Заведение", name, address));
        t.addCell(party("Сервис", "FoodSave", "foodsave.kz"));
        return t;
    }

    private PdfPCell party(String label, String name, String sub) {
        PdfPCell c = plainCell();
        c.addElement(new Paragraph(label, PdfBrand.regular(8.5f, PdfBrand.MUTED)));
        c.addElement(new Paragraph(name, PdfBrand.bold(11, PdfBrand.INK)));
        if (sub != null && !sub.isBlank()) c.addElement(new Paragraph(sub, PdfBrand.regular(9, PdfBrand.MUTED)));
        return c;
    }

    private PdfPTable summary(SettlementMonth row, BigDecimal rate) throws Exception {
        PdfPTable t = new PdfPTable(4);
        t.setWidthPercentage(100);
        t.setWidths(new float[]{1, 1, 1, 1});
        t.addCell(tile("Продажи через FoodSave", money(row.sales())));
        t.addCell(tile("Заказов", String.valueOf(row.orders())));
        t.addCell(tile(rate == null ? "Комиссия" : "Комиссия " + percent(rate), money(row.commission())));
        t.addCell(tile("Оплачено", money(row.paid())));
        return t;
    }

    private PdfPCell tile(String label, String value) {
        PdfPCell c = plainCell();
        c.setBackgroundColor(PdfBrand.TILE);
        c.setBorder(Rectangle.BOX);
        c.setBorderColor(Color.WHITE);
        c.setBorderWidth(3);
        c.setPadding(10);
        c.addElement(new Paragraph(label, PdfBrand.regular(8.5f, PdfBrand.MUTED)));
        Paragraph v = new Paragraph(value, PdfBrand.bold(14, PdfBrand.INK));
        v.setSpacingBefore(4);
        c.addElement(v);
        return c;
    }

    private PdfPTable payable(SettlementMonth row) throws Exception {
        PdfPTable t = new PdfPTable(2);
        t.setWidthPercentage(100);
        t.setWidths(new float[]{3, 2});
        t.setSpacingBefore(8);

        String label = row.closed() ? "К оплате FoodSave" : "Начислено на сегодня";
        String sub = row.closed() ? "Срок оплаты — до " + row.dueDate().format(DAY) : "Месяц ещё не закончился · срок оплаты — до " + row.dueDate().format(DAY);
        PdfPCell left = plainCell();
        left.setBackgroundColor(PdfBrand.GREEN_SOFT);
        left.setPadding(12);
        left.addElement(new Paragraph(label, PdfBrand.bold(11, PdfBrand.DARK_GREEN)));
        left.addElement(new Paragraph(sub, PdfBrand.regular(9, PdfBrand.MUTED)));
        t.addCell(left);

        PdfPCell right = plainCell();
        right.setBackgroundColor(PdfBrand.GREEN_SOFT);
        right.setPadding(12);
        right.setVerticalAlignment(Element.ALIGN_MIDDLE);
        Paragraph amount = new Paragraph(money(row.outstanding()), PdfBrand.bold(18, PdfBrand.DARK_GREEN));
        amount.setAlignment(Element.ALIGN_RIGHT);
        right.addElement(amount);
        Paragraph status = new Paragraph(statusLabel(row), PdfBrand.regular(9, PdfBrand.GREEN));
        status.setAlignment(Element.ALIGN_RIGHT);
        right.addElement(status);
        t.addCell(right);
        return t;
    }

    private PdfPTable operations(List<Line> lines) throws Exception {
        PdfPTable t = new PdfPTable(5);
        t.setWidthPercentage(100);
        t.setWidths(new float[]{0.6f, 2.2f, 2.4f, 1.8f, 1.8f});
        t.setHeaderRows(1);
        Font head = PdfBrand.bold(8.5f, PdfBrand.MUTED);
        String[] titles = {"№", "Дата и время", "Операция", "Сумма заказа", "Комиссия"};
        for (int i = 0; i < titles.length; i++) {
            PdfPCell c = cell(titles[i], head, i >= 3);
            c.setBackgroundColor(PdfBrand.TILE);
            t.addCell(c);
        }

        Font body = PdfBrand.regular(9, PdfBrand.INK);
        BigDecimal sales = BigDecimal.ZERO, commission = BigDecimal.ZERO;
        int n = 1;
        for (Line l : lines) {
            boolean payment = l.paid() != null;
            Font rowFont = l.voided() ? PdfBrand.regular(9, PdfBrand.MUTED) : body;
            t.addCell(cell(String.valueOf(n++), PdfBrand.regular(9, PdfBrand.MUTED), false));
            t.addCell(cell(l.at().atZone(ALMATY).format(ROW_TIME), rowFont, false));
            t.addCell(cell(l.kind(), payment ? PdfBrand.bold(9, PdfBrand.GREEN) : rowFont, false));
            t.addCell(cell(payment ? money(l.paid()) : l.orderAmount() == null ? "—" : money(l.orderAmount()), rowFont, true));
            t.addCell(cell(l.commission() == null ? "—" : money(l.commission()), rowFont, true));
            if (l.orderAmount() != null && !l.voided() && !payment) sales = sales.add(l.orderAmount());
            if (l.commission() != null) commission = commission.add(l.commission());
        }

        Font total = PdfBrand.bold(9.5f, PdfBrand.INK);
        PdfPCell label = cell("Итого по продажам", total, false);
        label.setColspan(3);
        label.setBorder(Rectangle.TOP);
        label.setBorderColor(PdfBrand.INK);
        t.addCell(label);
        PdfPCell s = cell(money(sales), total, true);
        s.setBorder(Rectangle.TOP);
        s.setBorderColor(PdfBrand.INK);
        t.addCell(s);
        PdfPCell c = cell(money(commission), total, true);
        c.setBorder(Rectangle.TOP);
        c.setBorderColor(PdfBrand.INK);
        t.addCell(c);
        return t;
    }

    private PdfPTable signatures(PartnerResponse partner) {
        PdfPTable t = new PdfPTable(2);
        t.setWidthPercentage(100);
        t.setSpacingBefore(36);
        t.setKeepTogether(true);
        t.addCell(signature("От FoodSave"));
        t.addCell(signature(partner == null || partner.getName().isBlank() ? "От заведения" : "От заведения «" + partner.getName() + "»"));
        return t;
    }

    private PdfPCell signature(String who) {
        PdfPCell c = plainCell();
        c.setPaddingRight(24);
        c.addElement(new Paragraph(who, PdfBrand.regular(9, PdfBrand.MUTED)));
        Paragraph line = new Paragraph("______________________ / ______________", PdfBrand.regular(10, PdfBrand.INK));
        line.setSpacingBefore(22);
        c.addElement(line);
        c.addElement(new Paragraph("подпись                              расшифровка", PdfBrand.regular(7.5f, PdfBrand.MUTED)));
        return c;
    }

    private static PdfPCell cell(String text, Font font, boolean right) {
        PdfPCell c = new PdfPCell(new Phrase(text, font));
        c.setBorder(Rectangle.BOTTOM);
        c.setBorderColor(PdfBrand.LINE);
        c.setPaddingTop(6);
        c.setPaddingBottom(7);
        c.setPaddingLeft(6);
        c.setPaddingRight(6);
        c.setVerticalAlignment(Element.ALIGN_MIDDLE);
        c.setHorizontalAlignment(right ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT);
        return c;
    }

    private static PdfPCell plainCell() {
        PdfPCell c = new PdfPCell();
        c.setBorder(Rectangle.NO_BORDER);
        c.setPadding(0);
        return c;
    }

    // ---------------------------------------------------------------- formatting

    private static String monthTitle(YearMonth ym) {
        return ym.atDay(1).format(MONTH);
    }

    private static String statusLabel(SettlementMonth row) {
        if (!row.closed() && !"PAID".equals(row.status()) && !"NOTHING_DUE".equals(row.status())) return "Начисляется";
        return switch (row.status()) {
            case "PAID" -> "Оплачено";
            case "PARTIAL" -> "Оплачено частично";
            case "UNPAID" -> "Не оплачено";
            default -> "Нет начислений";
        };
    }

    private static String percent(BigDecimal rate) {
        return rate.stripTrailingZeros().toPlainString().replace('.', ',') + "%";
    }

    /** «12 345 ₸» или «12 345,50 ₸»: пробел-разделитель тысяч, копейки только если есть. */
    static String money(BigDecimal value) {
        if (value == null) return "—";
        DecimalFormatSymbols sym = new DecimalFormatSymbols(RU);
        sym.setGroupingSeparator(' ');
        sym.setDecimalSeparator(',');
        sym.setMinusSign('−');
        boolean whole = value.setScale(0, RoundingMode.HALF_UP).compareTo(value) == 0;
        DecimalFormat f = new DecimalFormat(whole ? "#,##0" : "#,##0.00", sym);
        return f.format(value) + " ₸";
    }

    /** Для CSV — число без форматирования, чтобы Excel считал. */
    private static String plain(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }
}
