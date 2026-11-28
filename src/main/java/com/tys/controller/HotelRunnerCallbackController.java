package com.tys.controller;

import com.tys.channel.ChannelSettingsService;
import com.tys.channel.ChannelSyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * HotelRunner anlık rezervasyon bildirimi (Realtime Push). HotelRunner adresi şöyle çağırır:
 * POST {callback}?token=TOKEN&hr_id=HR_ID, form alanı "data" = rezervasyon JSON'u.
 * Oturum gerektirmez (/public); kimlik tesisin HR ID + token çiftiyle doğrulanır. Yanıt {"status":"ok"}.
 * Adres HTTPS olmalıdır (HotelRunner şartı) ve HotelRunner'a bildirilmelidir.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class HotelRunnerCallbackController {

    private final ChannelSyncService syncService;

    @PostMapping(value = ChannelSettingsService.CALLBACK_PATH,
            consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    public ResponseEntity<Map<String, String>> callback(@RequestParam(value = "hr_id", required = false) String hrId,
                                                        @RequestParam(value = "token", required = false) String token,
                                                        @RequestParam(value = "data", required = false) String data) {
        try {
            ChannelSyncService.PullSummary summary = syncService.handleCallback(hrId, token, data);
            log.info("HotelRunner anlık bildirimi işlendi (HR ID {}): {}", hrId, summary.message());
            return ResponseEntity.ok(Map.of("status", "ok"));
        } catch (ChannelSyncService.CallbackRejected ex) {
            if (ex.getStatus() == 401) {
                log.warn("HotelRunner bildirimi reddedildi: kimlik doğrulanamadı (HR ID {})", hrId);
            }
            return ResponseEntity.status(ex.getStatus()).body(Map.of("status", "error", "message", ex.getMessage()));
        } catch (RuntimeException ex) {
            // Teslim onayı verilmedi; HotelRunner rezervasyonu yeniden gönderir veya sonraki çekmede alınır
            log.warn("HotelRunner bildirimi işlenemedi (HR ID {}): {}", hrId, ex.getMessage());
            return ResponseEntity.status(503).body(Map.of("status", "error", "message", "temporarily unavailable"));
        }
    }
}
