package kz.foodsave.analyticsservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.analyticsservice.application.AnalyticsWindow;
import kz.foodsave.analyticsservice.application.BiService;
import kz.foodsave.analyticsservice.application.PushCampaignReport;
import kz.foodsave.analyticsservice.application.PushCampaignRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Период — как у остальных отчётов: days=N или from/to (дни Алматы включительно). */
@RestController
@RequestMapping({"/api/v1/admin/analytics", "/api/v1/admin/bi"})
@Tag(name = "Admin BI")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminPushCampaignController {

    private final PushCampaignRepository pushes;

    public AdminPushCampaignController(PushCampaignRepository pushes) {
        this.pushes = pushes;
    }

    @Operation(summary = "Пуши покупателям: отправлено → открыто → заказ за 24 часа → отписки, с контрольной группой",
            description = "Строка на каждый шаблон (kind=TEMPLATE) и на каждую рассылку (kind=BROADCAST). held / controlOrders24h — контрольная группа (пуш намеренно не отправлен), orderLift — прирост конверсии в заказ от пуша, unsubscribed24h — отписки за 24 часа после пуша. "
                    + "sent — дошло до FCM, opened — нажатия на пуш (события приложения PUSH_OPENED / "
                    + "NOTIFICATION_OPENED), orders24h — заказы получателя за 24 часа после пуша; заказ "
                    + "относится к последнему пушу перед ним. Данные копятся с момента включения отчёта.")
    @GetMapping("/push-campaigns")
    public PushCampaignReport pushCampaigns(@RequestParam(defaultValue = "30") int days,
                                            @RequestParam(required = false) String from,
                                            @RequestParam(required = false) String to) {
        AnalyticsWindow w = BiService.window(from, to, days);
        return PushCampaignReport.of(w.from(), w.to(), pushes.report(w.from(), w.to()));
    }
}
