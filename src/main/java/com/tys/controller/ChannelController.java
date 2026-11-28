package com.tys.controller;

import com.tys.channel.ChannelDtos.ActionResult;
import com.tys.channel.ChannelDtos.ApiLogView;
import com.tys.channel.ChannelDtos.ChannelReservationView;
import com.tys.channel.ChannelDtos.MappingRequest;
import com.tys.channel.ChannelDtos.MappingView;
import com.tys.channel.ChannelDtos.Settings;
import com.tys.channel.ChannelDtos.SettingsRequest;
import com.tys.channel.ChannelDtos.Summary;
import com.tys.channel.ChannelSettingsService;
import com.tys.channel.ChannelSyncService;
import com.tys.channel.hotelrunner.HotelRunnerException;
import com.tys.security.CurrentActor;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Kanal Yönetimi (HotelRunner). Yalnız oturumdaki işletme kendi bağlantısını görür ve değiştirir. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/channel")
public class ChannelController {

    private final ChannelSettingsService settingsService;
    private final ChannelSyncService syncService;
    private final CurrentActor currentActor;

    @GetMapping("/hotelrunner")
    public Settings settings() {
        return settingsService.settings(currentActor.requireCompanyId());
    }

    @PutMapping("/hotelrunner")
    public Settings save(@RequestBody SettingsRequest request) {
        return settingsService.save(currentActor.requireCompanyId(), request);
    }

    @PostMapping("/hotelrunner/test")
    public ActionResult test() {
        Long companyId = currentActor.requireCompanyId();
        String message = settingsService.testConnection(companyId);
        return new ActionResult(message, settingsService.settings(companyId));
    }

    @PostMapping("/hotelrunner/sync")
    public ActionResult sync() {
        Long companyId = currentActor.requireCompanyId();
        String message = syncService.syncNow(companyId);
        return new ActionResult(message, settingsService.settings(companyId));
    }

    @PostMapping("/hotelrunner/full-refresh")
    public ActionResult fullRefresh() {
        Long companyId = currentActor.requireCompanyId();
        String message = syncService.fullRefresh(companyId);
        return new ActionResult(message, settingsService.settings(companyId));
    }

    @GetMapping("/hotelrunner/mapping")
    public MappingView mapping() {
        return settingsService.mapping(currentActor.requireCompanyId());
    }

    @PutMapping("/hotelrunner/mapping")
    public MappingView saveMapping(@RequestBody MappingRequest request) {
        return settingsService.saveMapping(currentActor.requireCompanyId(), request == null ? List.of() : request.mappings());
    }

    @GetMapping("/hotelrunner/logs")
    public List<ApiLogView> logs() {
        return settingsService.apiLogs(currentActor.requireCompanyId());
    }

    @GetMapping("/reservations")
    public List<ChannelReservationView> reservations() {
        return settingsService.reservations(currentActor.requireCompanyId());
    }

    @PostMapping("/reservations/{id}/retry")
    public ChannelReservationView retry(@PathVariable Long id) {
        return settingsService.retry(currentActor.requireCompanyId(), id);
    }

    @PostMapping("/reservations/{id}/resolve")
    public ChannelReservationView resolve(@PathVariable Long id) {
        return settingsService.resolve(currentActor.requireCompanyId(), id);
    }

    @GetMapping("/summary")
    public Summary summary() {
        return settingsService.summary(currentActor.requireCompanyId());
    }

    /** HotelRunner hatası ekranda gösterilir (502: dış servis). Token mesajlarda yer almaz. */
    @ExceptionHandler(HotelRunnerException.class)
    public ResponseEntity<Map<String, String>> hotelRunnerError(HotelRunnerException ex) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> busy(IllegalStateException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message",
                ex.getMessage() == null ? "İşlem yapılamadı." : ex.getMessage()));
    }
}
