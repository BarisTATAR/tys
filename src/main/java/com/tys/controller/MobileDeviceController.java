package com.tys.controller;

import com.tys.mobile.MobileDeviceService;
import com.tys.security.CurrentActor;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Mobil uygulama (mobile-expo) bildirim kaydı. Yalnız işletme oturumu; yönetici oturumu bildirim almaz.
 * Uygulama girişte POST, çıkışta DELETE gönderir (tys-fe/src/mobile/shellBridge.js).
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/mobile")
public class MobileDeviceController {

    public record DeviceRequest(String token, String platform) {
    }

    private final MobileDeviceService deviceService;
    private final CurrentActor currentActor;

    @PostMapping("/devices")
    public ResponseEntity<Void> register(@RequestBody(required = false) DeviceRequest request) {
        Long companyId = currentActor.requireCompanyId();
        deviceService.register(companyId, request == null ? null : request.token(), request == null ? null : request.platform());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/devices")
    public ResponseEntity<Void> unregister(@RequestBody(required = false) DeviceRequest request) {
        Long companyId = currentActor.requireCompanyId();
        deviceService.unregister(companyId, request == null ? null : request.token());
        return ResponseEntity.noContent().build();
    }
}
