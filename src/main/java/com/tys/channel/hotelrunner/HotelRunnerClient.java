package com.tys.channel.hotelrunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tys.channel.ChannelApiLogService;
import com.tys.channel.hotelrunner.HotelRunnerModels.DailyUpdate;
import com.tys.channel.hotelrunner.HotelRunnerModels.ReservationPage;
import com.tys.channel.hotelrunner.HotelRunnerModels.Room;
import com.tys.channel.hotelrunner.HotelRunnerModels.RoomList;
import com.tys.channel.hotelrunner.HotelRunnerModels.StatusResult;
import com.tys.channel.hotelrunner.HotelRunnerModels.UpdateResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.DefaultUriBuilderFactory;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * HotelRunner REST API istemcisi (https://developers.hotelrunner.com/custom-apps/rest-api).
 * Kimlik: tesis başına HR_ID + TOKEN, sorgu parametresi olarak gönderilir. Token kayıtlara ve hata mesajlarına yazılmaz.
 * Her istek önce {@link HotelRunnerRateLimiter}'dan hak alır ve {@link ChannelApiLogService} ile kaydedilir.
 */
@Component
public class HotelRunnerClient {

    public record Credentials(Long companyId, String hrId, String token) {
    }

    private record Raw(int status, String body) {
    }

    static final String ROOMS_PATH = "/api/v2/apps/rooms";
    static final String RESERVATIONS_PATH = "/api/v2/apps/reservations";
    static final String CONFIRM_DELIVERY_PATH = "/api/v2/apps/reservations/~";
    static final String STATE_UPDATE_PATH = "/api/v2/apps/reservations/fire";
    static final String DAILY_UPDATE_PATH = "/api/v2/apps/rooms/daily";

    private final RestClient http;
    private final ObjectMapper objectMapper;
    private final HotelRunnerRateLimiter rateLimiter;
    private final ChannelApiLogService apiLog;

    @Autowired
    public HotelRunnerClient(
            @Value("${hotelrunner.base-url:https://app.hotelrunner.com}") String baseUrl,
            @Value("${hotelrunner.connect-timeout-ms:10000}") long connectTimeoutMs,
            @Value("${hotelrunner.read-timeout-ms:30000}") long readTimeoutMs,
            ObjectMapper objectMapper,
            HotelRunnerRateLimiter rateLimiter,
            ChannelApiLogService apiLog) {
        this(builder(baseUrl, connectTimeoutMs, readTimeoutMs), objectMapper, rateLimiter, apiLog);
    }

    HotelRunnerClient(RestClient.Builder builder, ObjectMapper objectMapper,
                      HotelRunnerRateLimiter rateLimiter, ChannelApiLogService apiLog) {
        this.http = builder.build();
        this.objectMapper = objectMapper;
        this.rateLimiter = rateLimiter;
        this.apiLog = apiLog;
    }

    static RestClient.Builder builder(String baseUrl, long connectTimeoutMs, long readTimeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        // Sorgu değerleri tam kodlanır ("+" gibi karakterler token içinde bozulmasın)
        DefaultUriBuilderFactory uriFactory = new DefaultUriBuilderFactory(baseUrl);
        uriFactory.setEncodingMode(DefaultUriBuilderFactory.EncodingMode.TEMPLATE_AND_VALUES);
        return RestClient.builder().uriBuilderFactory(uriFactory).requestFactory(factory);
    }

    /** Tesisin oda tipleri ve fiyat planları. */
    public List<Room> getRooms(Credentials credentials) {
        Raw raw = send(credentials, "ROOMS", HttpMethod.GET, ROOMS_PATH, Map.of(), null);
        RoomList list = parse(raw.body(), RoomList.class, "oda listesi");
        return list.rooms() == null ? List.of() : list.rooms();
    }

    /** Teslim onayı verilmemiş yeni / değişen / iptal edilen rezervasyonlar. */
    public ReservationPage getUndeliveredReservations(Credentials credentials, int perPage) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("undelivered", "true");
        params.put("per_page", String.valueOf(perPage));
        Raw raw = send(credentials, "RESERVATIONS", HttpMethod.GET, RESERVATIONS_PATH, params, null);
        ReservationPage page = parse(raw.body(), ReservationPage.class, "rezervasyon listesi");
        return page.reservations() == null ? new ReservationPage(List.of(), 0, 1, 1) : page;
    }

    /** Rezervasyon (yeni, değişiklik veya iptal) mesajının işlendiğini bildirir; HotelRunner onu tekrar göndermez. */
    public void confirmDelivery(Credentials credentials, String messageUid, String pmsNumber) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("message_uid", messageUid);
        if (pmsNumber != null && !pmsNumber.isBlank()) {
            params.put("pms_number", pmsNumber);
        }
        Raw raw = send(credentials, "CONFIRM_DELIVERY", HttpMethod.PUT, CONFIRM_DELIVERY_PATH, params, null);
        requireOk(raw.body(), "Teslim onayı");
    }

    /** Rezervasyonu HotelRunner'da onaylar (event=confirm). Yalnız requires_response=true rezervasyonlarda geçerlidir. */
    public void confirmReservation(Credentials credentials, String hrNumber) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("hr_number", hrNumber);
        params.put("event", "confirm");
        Raw raw = send(credentials, "CONFIRM_RESERVATION", HttpMethod.PUT, STATE_UPDATE_PATH, params, null);
        requireOk(raw.body(), "Rezervasyon onayı");
    }

    /** Günlük müsaitlik güncellemesi (en fazla 90 gün kaydı / istek). */
    public UpdateResult updateDaily(Credentials credentials, DailyUpdate update) {
        String json;
        try {
            json = objectMapper.writeValueAsString(update);
        } catch (Exception ex) {
            throw new HotelRunnerException("Müsaitlik isteği hazırlanamadı.", false, null);
        }
        Raw raw = send(credentials, "AVAILABILITY", HttpMethod.PUT, DAILY_UPDATE_PATH, Map.of(), json);
        return parse(raw.body(), UpdateResult.class, "müsaitlik yanıtı");
    }

    private Raw send(Credentials credentials, String operation, HttpMethod method, String path,
                     Map<String, String> params, String jsonBody) {
        if (credentials == null || isBlank(credentials.hrId()) || isBlank(credentials.token())) {
            throw new HotelRunnerException("HotelRunner HR ID ve token tanımlı değil.", false, null);
        }
        rateLimiter.acquire(credentials.hrId());
        Map<String, String> query = new LinkedHashMap<>();
        query.put("token", credentials.token());
        query.put("hr_id", credentials.hrId());
        query.putAll(params);
        // Kayda token yazılmaz
        String loggedRequest = jsonBody != null ? jsonBody : params.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("&"));
        long started = System.nanoTime();
        Raw raw;
        try {
            RestClient.RequestBodySpec spec = http.method(method).uri(builder -> {
                builder.path(path);
                Map<String, String> vars = new LinkedHashMap<>();
                int i = 0;
                for (Map.Entry<String, String> entry : query.entrySet()) {
                    String var = "v" + (i++);
                    builder.queryParam(entry.getKey(), "{" + var + "}");
                    vars.put(var, entry.getValue());
                }
                return builder.build(vars);
            }).accept(MediaType.APPLICATION_JSON);
            if (jsonBody != null) {
                spec = spec.contentType(MediaType.APPLICATION_JSON).body(jsonBody);
            }
            raw = spec.exchange((request, response) -> new Raw(
                    response.getStatusCode().value(),
                    new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
        } catch (ResourceAccessException ex) {
            long ms = (System.nanoTime() - started) / 1_000_000;
            String message = "HotelRunner'a bağlanılamadı (" + rootMessage(ex) + ").";
            apiLog.record(credentials.companyId(), operation, method.name(), path, null, false, ms, loggedRequest, null, message);
            throw new HotelRunnerException(message, true, null);
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        boolean success = raw.status() >= 200 && raw.status() < 300;
        String error = success ? null : errorMessage(raw);
        // HTTP 200 olsa da gövdedeki durum "ok" değilse (ör. try_again, error) kayıt başarısız görünür;
        // sonucu yorumlamak çağıranın işidir (müsaitlik yeniden gönderilir, onay hatası bildirilir).
        String bodyStatus = success ? bodyStatus(raw.body()) : null;
        boolean bodyOk = bodyStatus == null || "ok".equalsIgnoreCase(bodyStatus);
        String logError = error != null ? error : bodyOk ? null : bodyError(bodyStatus, raw.body());
        apiLog.record(credentials.companyId(), operation, method.name(), path, raw.status(), success && bodyOk, ms,
                loggedRequest, raw.body(), logError);
        if (!success) {
            boolean retryable = raw.status() == 429 || raw.status() >= 500;
            throw new HotelRunnerException(error, retryable, raw.status());
        }
        return raw;
    }

    private String errorMessage(Raw raw) {
        int status = raw.status();
        if (status == 401 || status == 403) {
            return "HotelRunner kimlik bilgileri (HR ID / token) geçersiz veya uygulamanın bu işleme yetkisi yok (" + status + ").";
        }
        if (status == 429) {
            return "HotelRunner istek sınırı aşıldı (429). Sonraki eşitlemede yeniden denenecek.";
        }
        if (status >= 500) {
            return "HotelRunner geçici hata verdi (" + status + "). Sonraki eşitlemede yeniden denenecek.";
        }
        String detail = serverMessage(raw.body());
        if (status == 404) {
            return "HotelRunner uç noktası bulunamadı (404)" + (detail != null ? ": " + detail : "")
                    + ". Teslim onayı için HotelRunner'ın uygulamanızda bu özelliği açması gerekebilir.";
        }
        return "HotelRunner isteği reddetti (" + status + ")" + (detail != null ? ": " + detail : ".");
    }

    /** Yanıt gövdesinin üst düzey "status" alanı (oda ve rezervasyon listelerinde yoktur). */
    private String bodyStatus(String body) {
        if (isBlank(body)) {
            return null;
        }
        try {
            JsonNode status = objectMapper.readTree(body).get("status");
            return status != null && status.isTextual() ? status.asText() : null;
        } catch (Exception ignored) {
            return null; // JSON değil
        }
    }

    private String bodyError(String status, String body) {
        String detail = serverMessage(body);
        String text = "HotelRunner \"" + truncate(status, 40) + "\" döndü";
        return detail != null && !detail.equals(status) && !"[]".equals(detail) ? text + ": " + detail : text + ".";
    }

    private String serverMessage(String body) {
        if (isBlank(body)) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            for (String key : new String[]{"message", "error", "errors"}) {
                JsonNode value = node.get(key);
                if (value != null && !value.isNull()) {
                    String text = value.isTextual() ? value.asText() : value.toString();
                    return truncate(text, 300);
                }
            }
        } catch (Exception ignored) {
            // JSON değil
        }
        return null;
    }

    private void requireOk(String body, String label) {
        StatusResult result = parse(body, StatusResult.class, label.toLowerCase());
        if (!result.ok()) {
            throw new HotelRunnerException(label + " reddedildi: "
                    + (result.message() != null ? result.message() : String.valueOf(result.status())), false, null);
        }
    }

    private <T> T parse(String body, Class<T> type, String label) {
        try {
            return objectMapper.readValue(body, type);
        } catch (Exception ex) {
            throw new HotelRunnerException("HotelRunner " + label + " okunamadı (beklenmeyen yanıt).", true, null);
        }
    }

    private static String rootMessage(Throwable ex) {
        Throwable root = ex;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String name = root.getClass().getSimpleName();
        return root.getMessage() == null ? name : name + ": " + truncate(root.getMessage(), 120);
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
