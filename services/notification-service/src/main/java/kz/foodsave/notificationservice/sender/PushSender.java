package kz.foodsave.notificationservice.sender;

import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidNotification;
import com.google.firebase.messaging.ApnsConfig;
import com.google.firebase.messaging.Aps;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.Notification;
import com.google.firebase.messaging.SendResponse;
import kz.foodsave.notificationservice.domain.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * FCM push через Firebase Admin SDK. Реальная отправка при заданном
 * {@code FCM_SERVICE_ACCOUNT_JSON} и {@code FCM_DRY_RUN=false};
 * иначе dry-run (лог).
 *
 * <p>Много токенов — одним multicast-запросом (до 500 за раз), а не по
 * запросу на устройство. По каждому токену возвращаем исход и признак
 * «токен мёртв навсегда» — такой токен вызывающий код отключает, чтобы
 * не стучаться в него при каждой рассылке.</p>
 */
@Component
public class PushSender implements ChannelSender {

    private static final Logger log = LoggerFactory.getLogger(PushSender.class);
    /** Предел FCM на один multicast. */
    static final int MULTICAST_LIMIT = 500;

    /**
     * Ключ data, по которому пуш уходит в «громкий» канал. Приложение его тоже
     * видит (и может по нему решить, как показать пуш при открытом экране).
     */
    public static final String CHANNEL_KEY = "channel";
    /** Канал «Заказы» в FoodSave Partner: свой звук, вибрация, высокая важность. */
    public static final String ORDERS_CHANNEL = "orders_high";
    /** Звук канала: res/raw/order_chime.wav (Android), Runner/order_chime.caf (iOS). */
    static final String ORDERS_SOUND = "order_chime";

    private final boolean dryRun;
    private final FirebaseMessaging fcm;
    /**
     * iOS interruption-level time-sensitive пробивает «Фокус», но работает только
     * с entitlement com.apple.developer.usernotifications.time-sensitive в приложении.
     * Пока его нет — выключено.
     */
    private final boolean timeSensitive;

    public PushSender(@Value("${foodsave.notification.fcm.dry-run:true}") boolean dryRun,
                      ObjectProvider<FirebaseMessaging> fcmProvider) {
        this(dryRun, fcmProvider, false);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PushSender(@Value("${foodsave.notification.fcm.dry-run:true}") boolean dryRun,
                      ObjectProvider<FirebaseMessaging> fcmProvider,
                      @Value("${foodsave.notification.apns.time-sensitive:false}") boolean timeSensitive) {
        this.dryRun = dryRun;
        this.fcm = fcmProvider.getIfAvailable();
        this.timeSensitive = timeSensitive;
    }

    /** Исход отправки на один токен. */
    public record Outcome(String token, boolean success, String messageId, String error, boolean permanent) {}

    @Override public Channel channel() { return Channel.PUSH; }

    @Override
    public String send(String fcmToken, String title, String body) {
        return send(fcmToken, title, body, Map.of());
    }

    @Override
    public String send(String fcmToken, String title, String body, Map<String, String> data) {
        Outcome o = sendMulticast(List.of(fcmToken), title, body, data).get(0);
        if (!o.success()) throw new RuntimeException(o.error());
        return o.messageId();
    }

    /**
     * Отправка на много токенов. Порядок результата совпадает с порядком
     * {@code tokens}. Сбой всего запроса (сеть, ключ сервиса) — временный:
     * токены при этом не считаются мёртвыми.
     */
    public List<Outcome> sendMulticast(List<String> tokens, String title, String body, Map<String, String> data) {
        List<Outcome> out = new ArrayList<>(tokens.size());
        if (tokens.isEmpty()) return out;
        Map<String, String> payload = data == null ? Map.of() : data;
        if (dryRun) {
            for (String t : tokens) {
                log.info("[FCM-DRYRUN] token={}... title='{}' body='{}' data={}",
                        t.substring(0, Math.min(8, t.length())), title, body, payload);
                out.add(new Outcome(t, true, "dryrun-" + UUID.randomUUID(), null, false));
            }
            return out;
        }
        if (fcm == null) {
            for (String t : tokens) {
                out.add(new Outcome(t, false, null, "FCM is enabled but Firebase Admin SDK is unavailable", false));
            }
            return out;
        }
        for (int from = 0; from < tokens.size(); from += MULTICAST_LIMIT) {
            List<String> chunk = tokens.subList(from, Math.min(tokens.size(), from + MULTICAST_LIMIT));
            try {
                if (chunk.size() == 1) {
                    // Один токен — обычный send: так ошибка приходит с кодом, без обёртки batch.
                    String id = fcm.send(message(chunk.get(0), title, body, payload));
                    out.add(new Outcome(chunk.get(0), true, id, null, false));
                    continue;
                }
                BatchResponse r = fcm.sendEachForMulticast(multicast(chunk, title, body, payload));
                List<SendResponse> responses = r.getResponses();
                for (int i = 0; i < chunk.size(); i++) {
                    SendResponse sr = responses.get(i);
                    if (sr.isSuccessful()) {
                        out.add(new Outcome(chunk.get(i), true, sr.getMessageId(), null, false));
                    } else {
                        FirebaseMessagingException ex = sr.getException();
                        out.add(new Outcome(chunk.get(i), false, null, describe(ex), isPermanent(ex)));
                    }
                }
                log.info("FCM multicast sent={} failed={}", r.getSuccessCount(), r.getFailureCount());
            } catch (FirebaseMessagingException ex) {
                // Для одиночного send — ошибка этого токена.
                for (String t : chunk) out.add(new Outcome(t, false, null, describe(ex), isPermanent(ex)));
            } catch (Exception ex) {
                for (String t : chunk) {
                    out.add(new Outcome(t, false, null, "FCM send failed: " + ex.getMessage(), false));
                }
            }
        }
        return out;
    }

    /** Один пуш из пачки: у каждого получателя свои data (id строки во входящих). */
    public record Request(String token, String title, String body, Map<String, String> data) {}

    /**
     * Пачка разных сообщений — {@code sendEach} по 500 за запрос (рассылки:
     * текст общий, а notificationId у каждого получателя свой).
     */
    public List<Outcome> sendBatch(List<Request> requests) {
        List<Outcome> out = new ArrayList<>(requests.size());
        if (requests.isEmpty()) return out;
        if (dryRun || fcm == null) {
            for (Request r : requests) {
                out.add(sendMulticast(List.of(r.token()), r.title(), r.body(), r.data()).get(0));
            }
            return out;
        }
        for (int from = 0; from < requests.size(); from += MULTICAST_LIMIT) {
            List<Request> chunk = requests.subList(from, Math.min(requests.size(), from + MULTICAST_LIMIT));
            try {
                List<Message> messages = chunk.stream()
                        .map(r -> message(r.token(), r.title(), r.body(), r.data() == null ? Map.of() : r.data()))
                        .toList();
                BatchResponse resp = fcm.sendEach(messages);
                List<SendResponse> responses = resp.getResponses();
                for (int i = 0; i < chunk.size(); i++) {
                    SendResponse sr = responses.get(i);
                    out.add(sr.isSuccessful()
                            ? new Outcome(chunk.get(i).token(), true, sr.getMessageId(), null, false)
                            : new Outcome(chunk.get(i).token(), false, null,
                                    describe(sr.getException()), isPermanent(sr.getException())));
                }
                log.info("FCM batch sent={} failed={}", resp.getSuccessCount(), resp.getFailureCount());
            } catch (Exception ex) {
                for (Request r : chunk) {
                    out.add(new Outcome(r.token(), false, null, "FCM send failed: " + ex.getMessage(), false));
                }
            }
        }
        return out;
    }

    /** Можно ли проверять токены у FCM: реальная отправка включена и SDK поднят. */
    public boolean canValidate() {
        return !dryRun && fcm != null;
    }

    /**
     * Проверка токенов без доставки: FCM {@code validate_only} (dryRun = true).
     * Пуш никому не приходит, а мёртвый токен (приложение удалено) получает
     * тот же UNREGISTERED, что и при настоящей отправке. Так находим «тихие»
     * удаления у тех, кому давно ничего не отправляли.
     *
     * <p>Порядок результата совпадает с {@code tokens}. Без FCM (локально,
     * dry-run режим сервиса) — пустой список: проверять нечем.</p>
     */
    public List<Outcome> validateTokens(List<String> tokens) {
        List<Outcome> out = new ArrayList<>(tokens.size());
        if (tokens.isEmpty() || !canValidate()) return out;
        for (int from = 0; from < tokens.size(); from += MULTICAST_LIMIT) {
            List<String> chunk = tokens.subList(from, Math.min(tokens.size(), from + MULTICAST_LIMIT));
            try {
                List<Message> messages = chunk.stream()
                        .map(t -> Message.builder().setToken(t).putData("validate", "1").build())
                        .toList();
                BatchResponse resp = fcm.sendEach(messages, true);
                List<SendResponse> responses = resp.getResponses();
                for (int i = 0; i < chunk.size(); i++) {
                    SendResponse sr = responses.get(i);
                    out.add(sr.isSuccessful()
                            ? new Outcome(chunk.get(i), true, sr.getMessageId(), null, false)
                            : new Outcome(chunk.get(i), false, null,
                                    describe(sr.getException()), isPermanent(sr.getException())));
                }
                log.info("FCM validate ok={} failed={}", resp.getSuccessCount(), resp.getFailureCount());
            } catch (Exception ex) {
                // Сбой всего запроса — временный: токены не трогаем.
                for (String t : chunk) {
                    out.add(new Outcome(t, false, null, "FCM validate failed: " + ex.getMessage(), false));
                }
            }
        }
        return out;
    }

    private static String describe(FirebaseMessagingException ex) {
        if (ex == null) return "FCM send failed";
        MessagingErrorCode code = ex.getMessagingErrorCode();
        return "FCM send failed: " + (code == null ? "" : code.name() + " ") + ex.getMessage();
    }

    /**
     * Токен больше никогда не примет пуш: приложение удалено, токен сменился,
     * токен от другого Firebase-проекта, APNs отключил токен. Временные ошибки
     * (квота, недоступность, неверный APNs-ключ проекта) сюда не относятся —
     * их чинят на нашей стороне, а токен остаётся рабочим.
     */
    static boolean isPermanent(FirebaseMessagingException ex) {
        if (ex == null) return false;
        MessagingErrorCode code = ex.getMessagingErrorCode();
        String msg = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase(Locale.ROOT);
        if (code == MessagingErrorCode.UNREGISTERED || code == MessagingErrorCode.SENDER_ID_MISMATCH) return true;
        if (code == MessagingErrorCode.INVALID_ARGUMENT) {
            // INVALID_ARGUMENT бывает и из-за полезной нагрузки — мёртв только сам токен.
            return msg.contains("registration token");
        }
        return isPermanentMessage(msg);
    }

    /** Те же признаки по тексту — для старых записей delivery_log и ошибок без кода. */
    public static boolean isPermanentMessage(String message) {
        if (message == null) return false;
        String m = message.toLowerCase(Locale.ROOT);
        return m.contains("notregistered") || m.contains("unregistered")
                || m.contains("invalidregistration")
                || m.contains("requested entity was not found")
                || m.contains("not a valid fcm registration token")
                || m.contains("device token is disabled")
                || m.contains("sender_id_mismatch") || m.contains("senderid mismatch");
    }

    private static Notification notification(String title, String body) {
        return Notification.builder().setTitle(title == null ? "FoodSave" : title).setBody(body).build();
    }

    static boolean loud(Map<String, String> data) {
        return data != null && ORDERS_CHANNEL.equals(data.get(CHANNEL_KEY));
    }

    /**
     * Высокий приоритет и звук. Заказы заведению — в канал «Заказы» со своим
     * звуком и вибрацией: «Новый заказ» должен будить телефон на кассе.
     */
    static AndroidConfig android(Map<String, String> data) {
        AndroidNotification.Builder n = AndroidNotification.builder();
        if (loud(data)) {
            n.setChannelId(ORDERS_CHANNEL)
                    .setSound(ORDERS_SOUND)
                    .setDefaultVibrateTimings(true)
                    .setPriority(AndroidNotification.Priority.MAX);
        } else {
            n.setSound("default");
        }
        return AndroidConfig.builder()
                .setPriority(AndroidConfig.Priority.HIGH)
                .setNotification(n.build())
                .build();
    }

    ApnsConfig apns(Map<String, String> data) {
        Aps.Builder aps = Aps.builder();
        if (loud(data)) {
            aps.setSound(ORDERS_SOUND + ".caf");
            if (timeSensitive) aps.putCustomData("interruption-level", "time-sensitive");
        } else {
            aps.setSound("default");
        }
        return ApnsConfig.builder().setAps(aps.build()).build();
    }

    private Message message(String token, String title, String body, Map<String, String> data) {
        return Message.builder()
                .setToken(token)
                .setNotification(notification(title, body))
                .setAndroidConfig(android(data))
                .setApnsConfig(apns(data))
                .putAllData(data)
                .build();
    }

    private MulticastMessage multicast(List<String> tokens, String title, String body, Map<String, String> data) {
        return MulticastMessage.builder()
                .addAllTokens(tokens)
                .setNotification(notification(title, body))
                .setAndroidConfig(android(data))
                .setApnsConfig(apns(data))
                .putAllData(data)
                .build();
    }
}
