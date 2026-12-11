package com.tys.mobile;

import com.tys.enums.ChannelReservationStatus;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Bildirim metinleri. Kilit ekranında göründükleri için misafir adı, TCKN, telefon gibi kişisel veri içermez;
 * yalnız kanal adı, tarih, oda sayısı ve TYS rezervasyon numarası yazılır.
 */
public final class MobilePushTexts {

    public static final String RESERVATIONS_PATH = "/rezervasyonlar";
    public static final String CHANNEL_PATH = "/kanal-yonetimi";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM");

    private MobilePushTexts() {
    }

    /** Kanal rezervasyonunun işlenme sonucu. */
    public record ChannelOutcome(ChannelReservationStatus previous, ChannelReservationStatus status, boolean created,
                                 boolean updated, Long reservationId, String hrNumber, String channel,
                                 LocalDate checkIn, LocalDate checkOut, Integer rooms) {
    }

    /**
     * Kanal rezervasyonu için bildirim; gerekmiyorsa null. Aynı durum tekrar gelirse (ör. ikinci iptal mesajı,
     * hâlâ ilgilenilmesi gereken kayıt) yeniden bildirilmez.
     */
    public static MobilePushEvent forChannelReservation(Long companyId, ChannelOutcome outcome) {
        if (companyId == null || outcome == null || outcome.status() == null) {
            return null;
        }
        String channel = channelName(outcome.channel());
        String stay = stay(outcome.checkIn(), outcome.checkOut());
        String number = outcome.reservationId() == null ? "" : " · #" + outcome.reservationId();
        return switch (outcome.status()) {
            case PROCESSED -> {
                if (outcome.created()) {
                    String rooms = outcome.rooms() == null || outcome.rooms() < 1 ? "" : " · " + outcome.rooms() + " oda";
                    yield new MobilePushEvent(companyId, "Yeni rezervasyon", channel + join(stay) + rooms + number, RESERVATIONS_PATH);
                }
                if (outcome.updated()) {
                    yield new MobilePushEvent(companyId, "Rezervasyon değişti", channel + join(stay) + number, RESERVATIONS_PATH);
                }
                yield null;
            }
            case CANCELLED -> outcome.previous() == ChannelReservationStatus.CANCELLED ? null
                    : new MobilePushEvent(companyId, "Rezervasyon iptal edildi", channel + " iptal etti" + join(stay) + number,
                    RESERVATIONS_PATH);
            case NEEDS_ATTENTION -> outcome.previous() == ChannelReservationStatus.NEEDS_ATTENTION ? null
                    : new MobilePushEvent(companyId, "Kanal rezervasyonu ilgilenilmeli",
                    channel + " rezervasyonu " + hr(outcome.hrNumber()) + "otomatik işlenemedi. Kanal Yönetimi'nden bakın.",
                    CHANNEL_PATH);
            case ERROR -> outcome.previous() == ChannelReservationStatus.ERROR ? null
                    : new MobilePushEvent(companyId, "Kanal rezervasyonu işlenemedi",
                    channel + " rezervasyonu " + hr(outcome.hrNumber()) + "geçici bir hata nedeniyle işlenemedi; yeniden denenecek.",
                    CHANNEL_PATH);
            case RESOLVED -> null;
        };
    }

    /** Senkron hatası: rezervasyon alınamadı ya da müsaitlik gönderilemedi. */
    public static MobilePushEvent syncFailure(Long companyId, String what) {
        return new MobilePushEvent(companyId, "Kanal senkron hatası", what + " Kanal Yönetimi'nden kontrol edin.", CHANNEL_PATH);
    }

    static String channelName(String channel) {
        String value = channel == null ? "" : channel.replaceAll("\\s+", " ").trim();
        if (value.isEmpty()) {
            return "HotelRunner";
        }
        return value.length() > 40 ? value.substring(0, 40) : value;
    }

    static String stay(LocalDate checkIn, LocalDate checkOut) {
        if (checkIn == null || checkOut == null) {
            return "";
        }
        return DAY.format(checkIn) + "–" + DAY.format(checkOut);
    }

    private static String join(String part) {
        return part.isEmpty() ? "" : " · " + part;
    }

    private static String hr(String hrNumber) {
        return hrNumber == null || hrNumber.isBlank() ? "" : hrNumber.trim() + " ";
    }
}
