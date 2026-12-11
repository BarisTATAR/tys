package com.tys.channel;

import com.tys.channel.hotelrunner.HotelRunnerException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Telefona "senkron hatası" bildirimi yalnız gerçek HotelRunner hatalarında gider. */
class ChannelSyncAlertTest {

    @Test
    void istekSiniriErtelemesiBildirilmez() {
        assertThat(ChannelSyncService.isAlertWorthy(
                new HotelRunnerException.RateLimited("HotelRunner dakikalık istek sınırı doldu."))).isFalse();
    }

    @Test
    void baglantiVeYanitHatalariBildirilir() {
        assertThat(ChannelSyncService.isAlertWorthy(
                new HotelRunnerException("HotelRunner'a bağlanılamadı.", true, null))).isTrue();
        assertThat(ChannelSyncService.isAlertWorthy(
                new HotelRunnerException("Kimlik doğrulanamadı.", false, 401))).isTrue();
    }
}
