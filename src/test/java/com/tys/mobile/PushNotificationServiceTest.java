package com.tys.mobile;

import com.tys.model.MobileDevice;
import com.tys.repository.MobileDeviceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class PushNotificationServiceTest {

    private static final String URL = "https://push.test/send";
    private static final MobilePushEvent EVENT =
            new MobilePushEvent(7L, "Yeni rezervasyon", "Booking.com · 12.12–14.12 · #5", "/rezervasyonlar");

    private MobileDeviceRepository devices;
    private RestClient.Builder builder;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        devices = mock(MobileDeviceRepository.class);
        builder = PushNotificationService.builder(URL);
        server = MockRestServiceServer.bindTo(builder).build();
    }

    private static MobileDevice device(String token) {
        MobileDevice device = new MobileDevice();
        device.setCompanyId(7L);
        device.setPushToken(token);
        device.setPlatform("ios");
        return device;
    }

    @Test
    void sendsToEveryDeviceOfTheCompanyAndForgetsUninstalledOnes() {
        when(devices.findByCompanyId(7L)).thenReturn(List.of(device("ExponentPushToken[aaaaaaaaaa]"), device("ExponentPushToken[bbbbbbbbbb]")));
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer gizli"))
                .andExpect(content().json("""
                        [{"to":"ExponentPushToken[aaaaaaaaaa]","title":"Yeni rezervasyon","body":"Booking.com · 12.12–14.12 · #5",
                          "sound":"default","priority":"high","channelId":"rezervasyon","data":{"path":"/rezervasyonlar"}},
                         {"to":"ExponentPushToken[bbbbbbbbbb]","title":"Yeni rezervasyon"}]
                        """))
                .andRespond(withSuccess("""
                        {"data":[{"status":"ok","id":"t1"},
                                 {"status":"error","message":"not registered","details":{"error":"DeviceNotRegistered"}}]}
                        """, MediaType.APPLICATION_JSON));

        int accepted = new PushNotificationService(devices, builder, true, "gizli").send(EVENT);

        server.verify();
        assertThat(accepted).isEqualTo(1);
        verify(devices).deleteByPushTokenIn(Set.of("ExponentPushToken[bbbbbbbbbb]"));
    }

    @Test
    void sendsInBatchesOfOneHundred() {
        List<MobileDevice> many = IntStream.range(0, 150).mapToObj(i -> device("ExponentPushToken[token" + 10000 + i + "]")).toList();
        when(devices.findByCompanyId(7L)).thenReturn(many);
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"data\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"data\":[]}", MediaType.APPLICATION_JSON));

        new PushNotificationService(devices, builder, true, "").send(EVENT);

        server.verify();
        verify(devices, never()).deleteByPushTokenIn(any());
    }

    @Test
    void noRequestWithoutDevicesOrWhenDisabled() {
        when(devices.findByCompanyId(7L)).thenReturn(List.of());
        assertThat(new PushNotificationService(devices, builder, true, "").send(EVENT)).isZero();

        when(devices.findByCompanyId(7L)).thenReturn(List.of(device("ExponentPushToken[aaaaaaaaaa]")));
        assertThat(new PushNotificationService(devices, builder, false, "").send(EVENT)).isZero();
        server.verify();
    }

    @Test
    void serviceErrorDoesNotEscapeTheListener() {
        when(devices.findByCompanyId(7L)).thenReturn(List.of(device("ExponentPushToken[aaaaaaaaaa]")));
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatCode(() -> new PushNotificationService(devices, builder, true, "").onPushEvent(EVENT)).doesNotThrowAnyException();
        server.verify();
    }
}
