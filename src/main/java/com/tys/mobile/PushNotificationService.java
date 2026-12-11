package com.tys.mobile;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.tys.model.MobileDevice;
import com.tys.repository.MobileDeviceRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Anlık bildirimleri Expo Push servisi üzerinden gönderir (Expo, Apple APNs ve Google FCM'e iletir).
 * Bildirim metni kişisel veri içermez (misafir adı, TCKN, telefon yok): kilit ekranında görünür.
 *
 * Ayarlar: app.push.enabled (varsayılan açık), app.push.expo-url, app.push.expo-access-token
 * (Expo hesabında "push güvenliği" açıksa gerekir; EXPO_ACCESS_TOKEN ortam değişkeni).
 */
@Slf4j
@Service
public class PushNotificationService {

    static final int BATCH_SIZE = 100;
    /** Mobil uygulamanın Android bildirim kanalı (mobile-expo/src/push.js → CHANNEL_ID). */
    static final String ANDROID_CHANNEL = "rezervasyon";

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ExpoTicket(String status, String id, String message, Map<String, Object> details) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ExpoResponse(List<ExpoTicket> data) {
    }

    private final MobileDeviceRepository devices;
    private final RestClient http;
    private final boolean enabled;
    private final String accessToken;

    @Autowired
    public PushNotificationService(MobileDeviceRepository devices,
                                   @Value("${app.push.enabled:true}") boolean enabled,
                                   @Value("${app.push.expo-url:https://exp.host/--/api/v2/push/send}") String url,
                                   @Value("${app.push.expo-access-token:}") String accessToken) {
        this(devices, builder(url), enabled, accessToken);
    }

    PushNotificationService(MobileDeviceRepository devices, RestClient.Builder builder, boolean enabled, String accessToken) {
        this.devices = devices;
        this.http = builder.build();
        this.enabled = enabled;
        this.accessToken = accessToken == null ? "" : accessToken.trim();
    }

    static RestClient.Builder builder(String url) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().baseUrl(url).requestFactory(factory);
    }

    /** İşlem tamamlandıktan sonra arka planda gönderir; hata rezervasyon işini etkilemez. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPushEvent(MobilePushEvent event) {
        try {
            send(event);
        } catch (RuntimeException ex) {
            log.warn("Mobil bildirim gönderilemedi (işletme {}): {}", event.companyId(), ex.getMessage());
        }
    }

    /** @return Expo'nun kabul ettiği bildirim sayısı */
    int send(MobilePushEvent event) {
        if (!enabled || event == null || event.companyId() == null) {
            return 0;
        }
        List<MobileDevice> targets = devices.findByCompanyId(event.companyId());
        if (targets.isEmpty()) {
            return 0;
        }
        int accepted = 0;
        Set<String> unregistered = new HashSet<>();
        for (int from = 0; from < targets.size(); from += BATCH_SIZE) {
            List<MobileDevice> batch = targets.subList(from, Math.min(from + BATCH_SIZE, targets.size()));
            List<Map<String, Object>> messages = batch.stream().map(device -> message(device.getPushToken(), event)).toList();
            ExpoResponse response = http.post()
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        if (!accessToken.isEmpty()) {
                            headers.setBearerAuth(accessToken);
                        }
                    })
                    .body(messages)
                    .retrieve()
                    .body(ExpoResponse.class);
            if (response == null || response.data() == null) {
                continue;
            }
            // Yanıttaki sıra, gönderilen mesajların sırasıyla aynıdır.
            for (int i = 0; i < response.data().size() && i < batch.size(); i++) {
                ExpoTicket ticket = response.data().get(i);
                if (ticket == null) {
                    continue;
                }
                if ("ok".equals(ticket.status())) {
                    accepted++;
                } else if (ticket.details() != null && "DeviceNotRegistered".equals(ticket.details().get("error"))) {
                    unregistered.add(batch.get(i).getPushToken());
                }
            }
        }
        if (!unregistered.isEmpty()) {
            // Uygulama silinmiş ya da bildirim kapatılmış: bu telefonlara bir daha gönderilmez.
            devices.deleteByPushTokenIn(unregistered);
        }
        return accepted;
    }

    private static Map<String, Object> message(String token, MobilePushEvent event) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("to", token);
        message.put("title", event.title());
        message.put("body", event.body());
        message.put("sound", "default");
        message.put("priority", "high");
        message.put("channelId", ANDROID_CHANNEL);
        if (event.path() != null) {
            message.put("data", Map.of("path", event.path()));
        }
        return message;
    }
}
