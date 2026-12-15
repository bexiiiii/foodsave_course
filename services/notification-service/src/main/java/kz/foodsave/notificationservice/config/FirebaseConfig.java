package kz.foodsave.notificationservice.config;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.ByteArrayInputStream;
import java.util.Base64;

/**
 * Firebase Admin SDK — инициализация из base64 service-account JSON
 * ({@code FCM_SERVICE_ACCOUNT_JSON}). Если ключ не задан — bean не создаётся,
 * PushSender остаётся в dry-run.
 */
@Configuration
public class FirebaseConfig {

    private static final Logger log = LoggerFactory.getLogger(FirebaseConfig.class);

    @Bean
    public FirebaseMessaging firebaseMessaging(
            @Value("${foodsave.notification.fcm.service-account-json:${FCM_SERVICE_ACCOUNT_JSON:}}") String saBase64,
            @Value("${foodsave.notification.fcm.project-id:${FCM_PROJECT_ID:}}") String projectId) {
        if (saBase64 == null || saBase64.isBlank()) {
            log.warn("FCM_SERVICE_ACCOUNT_JSON not set — FCM push disabled (dry-run only)");
            return null;
        }
        if (projectId == null || projectId.isBlank()) {
            log.error("FCM_PROJECT_ID not set — FCM push disabled");
            return null;
        }
        try {
            // Терпим мусор после base64 (комментарии/%): берём только валидные base64-символы.
            String cleaned = saBase64.replaceAll("[^A-Za-z0-9+/=]", "");
            byte[] json = Base64.getDecoder().decode(cleaned);
            GoogleCredentials creds = GoogleCredentials.fromStream(new ByteArrayInputStream(json));
            FirebaseApp app = FirebaseApp.getApps().isEmpty()
                    ? FirebaseApp.initializeApp(FirebaseOptions.builder()
                            .setCredentials(creds)
                            .setProjectId(projectId)
                            .build())
                    : FirebaseApp.getInstance();
            log.info("Firebase Admin SDK initialized (project={})", app.getOptions().getProjectId());
            return FirebaseMessaging.getInstance(app);
        } catch (Exception e) {
            log.error("Firebase init failed: {} — FCM push disabled", e.getMessage());
            return null;
        }
    }
}
