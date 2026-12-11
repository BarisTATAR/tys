package com.tys.mobile;

import com.tys.model.MobileDevice;
import com.tys.repository.MobileDeviceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MobileDeviceServiceTest {

    private static final String TOKEN = "ExponentPushToken[xXx_123-abcDEF]";

    private MobileDeviceRepository devices;
    private MobileDeviceService service;

    @BeforeEach
    void setUp() {
        devices = mock(MobileDeviceRepository.class);
        service = new MobileDeviceService(devices);
        when(devices.findByPushToken(anyString())).thenReturn(Optional.empty());
        when(devices.findByCompanyIdOrderByLastSeenAtDesc(any())).thenReturn(List.of());
    }

    @Test
    void registersNewDevice() {
        service.register(7L, " " + TOKEN + " ", "iOS");

        ArgumentCaptor<MobileDevice> saved = ArgumentCaptor.forClass(MobileDevice.class);
        verify(devices).save(saved.capture());
        assertThat(saved.getValue().getCompanyId()).isEqualTo(7L);
        assertThat(saved.getValue().getPushToken()).isEqualTo(TOKEN);
        assertThat(saved.getValue().getPlatform()).isEqualTo("ios");
        assertThat(saved.getValue().getCreatedAt()).isNotNull();
        assertThat(saved.getValue().getLastSeenAt()).isNotNull();
    }

    @Test
    void sameTokenMovesToTheCompanyNowSignedIn() {
        MobileDevice existing = new MobileDevice();
        existing.setCompanyId(3L);
        existing.setPushToken(TOKEN);
        existing.setPlatform("android");
        existing.setCreatedAt(LocalDateTime.now().minusDays(5));
        when(devices.findByPushToken(TOKEN)).thenReturn(Optional.of(existing));

        service.register(7L, TOKEN, "android");

        verify(devices).save(existing);
        assertThat(existing.getCompanyId()).isEqualTo(7L);
    }

    @Test
    void keepsAtMost25DevicesPerCompany() {
        List<MobileDevice> all = new ArrayList<>();
        IntStream.range(0, 27).forEach(i -> all.add(new MobileDevice()));
        when(devices.findByCompanyIdOrderByLastSeenAtDesc(7L)).thenReturn(all);

        service.register(7L, TOKEN, "ios");

        verify(devices).deleteAll(all.subList(25, 27));
    }

    @Test
    void rejectsInvalidTokenAndPlatform() {
        assertThatThrownBy(() -> service.register(7L, "https://kotu.example/", "ios")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.register(7L, null, "ios")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.register(7L, TOKEN, "windows")).isInstanceOf(ResponseStatusException.class);
        verify(devices, never()).save(any());
    }

    @Test
    void unregisterOnlyTouchesTheSignedInCompany() {
        service.unregister(7L, TOKEN);
        verify(devices).deleteByCompanyIdAndPushToken(7L, TOKEN);
    }

    @Test
    void unregisterWithoutTokenDoesNothing() {
        service.unregister(7L, " ");
        verifyNoInteractions(devices);
    }
}
