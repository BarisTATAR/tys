package com.tys.mobile;

import com.tys.enums.ChannelReservationStatus;
import com.tys.mobile.MobilePushTexts.ChannelOutcome;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static com.tys.enums.ChannelReservationStatus.CANCELLED;
import static com.tys.enums.ChannelReservationStatus.ERROR;
import static com.tys.enums.ChannelReservationStatus.NEEDS_ATTENTION;
import static com.tys.enums.ChannelReservationStatus.PROCESSED;
import static com.tys.enums.ChannelReservationStatus.RESOLVED;
import static org.assertj.core.api.Assertions.assertThat;

class MobilePushTextsTest {

    private static final LocalDate IN = LocalDate.of(2026, 12, 12);
    private static final LocalDate OUT = LocalDate.of(2026, 12, 14);

    private static MobilePushEvent event(ChannelReservationStatus previous, ChannelReservationStatus status,
                                         boolean created, boolean updated) {
        return MobilePushTexts.forChannelReservation(7L,
                new ChannelOutcome(previous, status, created, updated, 42L, "HR-1001", "Booking.com", IN, OUT, 2));
    }

    @Test
    void newReservation() {
        MobilePushEvent event = event(null, PROCESSED, true, false);
        assertThat(event).isEqualTo(new MobilePushEvent(7L, "Yeni rezervasyon",
                "Booking.com · 12.12–14.12 · 2 oda · #42", "/rezervasyonlar"));
    }

    @Test
    void changedReservation() {
        assertThat(event(PROCESSED, PROCESSED, false, true).title()).isEqualTo("Rezervasyon değişti");
        // Check-in yapılmış, tarih/oda aynı: değişiklik yok, bildirim yok
        assertThat(event(PROCESSED, PROCESSED, false, false)).isNull();
    }

    @Test
    void cancellationOnlyOnce() {
        MobilePushEvent event = event(PROCESSED, CANCELLED, false, false);
        assertThat(event.title()).isEqualTo("Rezervasyon iptal edildi");
        assertThat(event.body()).isEqualTo("Booking.com iptal etti · 12.12–14.12 · #42");
        assertThat(event(CANCELLED, CANCELLED, false, false)).isNull();
    }

    @Test
    void attentionAndErrorGoToChannelPage() {
        MobilePushEvent attention = event(null, NEEDS_ATTENTION, false, false);
        assertThat(attention.path()).isEqualTo("/kanal-yonetimi");
        assertThat(attention.body()).contains("HR-1001").contains("otomatik işlenemedi");
        assertThat(event(NEEDS_ATTENTION, NEEDS_ATTENTION, false, false)).isNull();

        assertThat(event(PROCESSED, ERROR, false, false).title()).isEqualTo("Kanal rezervasyonu işlenemedi");
        assertThat(event(ERROR, ERROR, false, false)).isNull();
        assertThat(event(NEEDS_ATTENTION, RESOLVED, false, false)).isNull();
    }

    @Test
    void textsCarryNoGuestData() {
        MobilePushEvent event = MobilePushTexts.forChannelReservation(7L,
                new ChannelOutcome(null, PROCESSED, true, false, 1L, "HR-1", null, null, null, null));
        assertThat(event.body()).isEqualTo("HotelRunner · #1");
    }

    @Test
    void syncFailure() {
        MobilePushEvent event = MobilePushTexts.syncFailure(7L, "Rezervasyonlar HotelRunner'dan alınamadı.");
        assertThat(event.title()).isEqualTo("Kanal senkron hatası");
        assertThat(event.path()).isEqualTo("/kanal-yonetimi");
    }
}
