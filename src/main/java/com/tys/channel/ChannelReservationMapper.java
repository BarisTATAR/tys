package com.tys.channel;

import com.tys.channel.hotelrunner.HotelRunnerModels.Address;
import com.tys.channel.hotelrunner.HotelRunnerModels.Reservation;
import com.tys.channel.hotelrunner.HotelRunnerModels.ReservationRoom;
import com.tys.enums.PaymentType;
import com.tys.enums.ReservationType;
import com.tys.validation.InputRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * HotelRunner rezervasyonunu TYS alanlarına çevirir. TYS giriş kurallarına (InputRules) uymayan değerler
 * düşürülmez: kayda yazılamayan bilgi (yabancı telefon, geçersiz TCKN …) rezervasyon açıklamasına eklenir.
 */
public final class ChannelReservationMapper {

    /** 2 yaşından küçükler bebek sayılır; diğer çocuklar oda kapasitesine dahildir. */
    public static final int BABY_MAX_AGE_EXCLUSIVE = 2;

    private static final Pattern NAME_DISALLOWED = Pattern.compile("[^\\p{L}\\p{M}\\s'’.\\-]");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private ChannelReservationMapper() {
    }

    public record GuestCounts(int adults, int children, int babies) {
    }

    /** Ad/soyad: TYS ad kuralına uymayan karakterler atılır; boş kalırsa null. */
    public static String personName(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = NAME_DISALLOWED.matcher(Normalizer.normalize(raw, Normalizer.Form.NFC)).replaceAll(" ");
        cleaned = SPACES.matcher(cleaned).replaceAll(" ").trim();
        // Harfle başlamalı
        int start = 0;
        while (start < cleaned.length() && !Character.isLetter(cleaned.charAt(start))) {
            start++;
        }
        cleaned = cleaned.substring(start).trim();
        if (cleaned.length() > 80) {
            cleaned = cleaned.substring(0, 80).trim();
        }
        return cleaned.isEmpty() ? null : cleaned;
    }

    /** [ad, soyad]. Ad boşsa "guest" alanı bölünür; o da yoksa "Misafir". */
    public static String[] guestName(Reservation reservation) {
        String first = personName(reservation.firstname());
        String last = personName(reservation.lastname());
        if (first == null && reservation.guest() != null) {
            String full = personName(reservation.guest());
            if (full != null) {
                int space = full.lastIndexOf(' ');
                if (space > 0 && last == null) {
                    first = full.substring(0, space).trim();
                    last = full.substring(space + 1).trim();
                } else {
                    first = full;
                }
            }
        }
        if (first == null) {
            first = "Misafir";
        }
        return new String[]{first, last};
    }

    /** Türkiye cep telefonu ise 10 hane (5XXXXXXXXX), değilse null (açıklamaya yazılır). */
    public static String mobilePhone(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            InputRules.requireMobile(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 12 && digits.startsWith("90")) {
            digits = digits.substring(2);
        }
        if (digits.length() == 11 && digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        return digits;
    }

    /** Yalnız T.C. vatandaşı ve geçerli TCKN ise. */
    public static String tckn(Reservation reservation) {
        String id = reservation.guestNationalId();
        if (id == null || id.isBlank()) {
            return null;
        }
        String digits = id.replaceAll("\\D", "");
        if (Boolean.FALSE.equals(reservation.guestIsCitizen())) {
            return null;
        }
        return InputRules.isValidTckn(digits) ? digits : null;
    }

    public static String email(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            InputRules.email(raw.trim());
            return raw.trim();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public static List<ReservationRoom> activeRooms(Reservation reservation) {
        List<ReservationRoom> active = new ArrayList<>();
        if (reservation.rooms() != null) {
            for (ReservationRoom room : reservation.rooms()) {
                if (room != null && !room.isCanceled()) {
                    active.add(room);
                }
            }
        }
        return active;
    }

    /** Yetişkin / çocuk / bebek sayıları (oda satırlarının toplamı). Yetişkin en az 1. */
    public static GuestCounts counts(List<ReservationRoom> rooms, Integer reservationTotalGuests) {
        int adults = 0;
        int children = 0;
        int babies = 0;
        for (ReservationRoom room : rooms) {
            int roomAdults = room.totalAdult() == null ? 0 : Math.max(0, room.totalAdult());
            int roomGuests = room.totalGuest() == null ? roomAdults : Math.max(roomAdults, room.totalGuest());
            int roomBabies = 0;
            if (room.childAges() != null) {
                for (Integer age : room.childAges()) {
                    if (age != null && age >= 0 && age < BABY_MAX_AGE_EXCLUSIVE) {
                        roomBabies++;
                    }
                }
            }
            int roomChildren = Math.max(0, roomGuests - roomAdults - roomBabies);
            adults += roomAdults;
            children += roomChildren;
            babies += roomBabies;
        }
        if (adults < 1) {
            int total = reservationTotalGuests == null ? 0 : reservationTotalGuests;
            adults = Math.max(1, total - children - babies);
        }
        return new GuestCounts(adults, children, babies);
    }

    /** Kahvaltı veya pansiyon içeren planlar "Oda Kahvaltı", diğerleri "Oda". */
    public static ReservationType reservationType(List<ReservationRoom> rooms) {
        for (ReservationRoom room : rooms) {
            String plan = ((room.mealPlan() == null ? "" : room.mealPlan()) + " "
                    + (room.mealPlanPresentation() == null ? "" : room.mealPlanPresentation())).toLowerCase(Locale.ROOT);
            if (plan.contains("breakfast") || plan.contains("board") || plan.contains("inclusive")
                    || plan.contains("kahvalt") || plan.contains("pansiyon") || plan.contains("her şey dahil")) {
                return ReservationType.ROOM_WITH_BREAKFAST;
            }
        }
        return ReservationType.ROOM_ONLY;
    }

    public static PaymentType paymentType(String payment) {
        return "cash".equalsIgnoreCase(payment) ? PaymentType.CASH : PaymentType.CREDIT_CARD;
    }

    public static boolean isTry(String currency) {
        return currency != null && (currency.equalsIgnoreCase("TRY") || currency.equalsIgnoreCase("TL"));
    }

    public static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    /** "Family Room ×2, Standard Room" */
    public static String roomSummary(List<ReservationRoom> rooms) {
        List<String> names = new ArrayList<>();
        for (ReservationRoom room : rooms) {
            String name = room.name() != null && !room.name().isBlank() ? room.name().trim() : room.inventoryCode();
            names.add(name == null ? "Oda" : name);
        }
        List<String> grouped = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (String name : names) {
            if (seen.contains(name)) {
                continue;
            }
            seen.add(name);
            long count = names.stream().filter(name::equals).count();
            grouped.add(count > 1 ? name + " ×" + count : name);
        }
        return clean(String.join(", ", grouped), 500);
    }

    /** Rezervasyon açıklaması: kaynak, kanal numarası, oda/pansiyon, tutar, ödeme, not ve kayda yazılamayan iletişim bilgisi. */
    public static String message(Reservation reservation, List<ReservationRoom> rooms, String unsavedPhone, boolean paymentRecorded) {
        List<String> lines = new ArrayList<>();
        String channel = reservation.channelDisplay() != null && !reservation.channelDisplay().isBlank()
                ? reservation.channelDisplay().trim() : reservation.channel();
        StringBuilder head = new StringBuilder("HotelRunner");
        if (channel != null && !channel.isBlank()) {
            head.append(" · ").append(channel.trim());
        }
        if (reservation.sourceDisplay() != null && !reservation.sourceDisplay().isBlank()
                && !reservation.sourceDisplay().equalsIgnoreCase(channel)) {
            head.append(" (").append(reservation.sourceDisplay().trim()).append(")");
        }
        head.append(" · ").append(reservation.hrNumber());
        if (reservation.providerNumber() != null && !reservation.providerNumber().isBlank()) {
            head.append(" · Kanal no: ").append(reservation.providerNumber().trim());
        }
        lines.add(head.toString());
        for (ReservationRoom room : rooms) {
            StringBuilder line = new StringBuilder("Oda: ");
            line.append(room.name() != null ? room.name().trim() : room.inventoryCode());
            if (room.mealPlanPresentation() != null && !room.mealPlanPresentation().isBlank()) {
                line.append(" (").append(room.mealPlanPresentation().trim()).append(")");
            }
            if (Boolean.TRUE.equals(room.nonRefundable())) {
                line.append(" · iade edilmez");
            }
            lines.add(line.toString());
        }
        if (reservation.total() != null) {
            StringBuilder money = new StringBuilder("Tutar: ")
                    .append(money(reservation.total()).toPlainString())
                    .append(' ').append(reservation.currency() == null ? "" : reservation.currency());
            if (reservation.paidAmount() != null && reservation.paidAmount().signum() > 0) {
                money.append(" · Ödenen: ").append(money(reservation.paidAmount()).toPlainString());
            }
            if (reservation.payment() != null && !reservation.payment().isBlank()) {
                money.append(" · Ödeme: ").append(paymentLabel(reservation.payment()));
            }
            lines.add(money.toString().trim());
            if (!paymentRecorded) {
                lines.add("Ödeme kaydı açılmadı (para birimi TL değil): tutarı TL olarak Ödemeler'den girin.");
            }
        }
        if (unsavedPhone != null && !unsavedPhone.isBlank()) {
            lines.add("Telefon: " + unsavedPhone.trim());
        }
        if (reservation.note() != null && !reservation.note().isBlank()) {
            lines.add("Not: " + reservation.note().trim());
        }
        return clean(String.join("\n", lines), InputRules.MAX_TEXT);
    }

    static String paymentLabel(String payment) {
        return switch (payment.toLowerCase(Locale.ROOT)) {
            case "cash" -> "otelde nakit";
            case "credit_card" -> "kredi kartı";
            case "bank_transfer" -> "havale/EFT";
            case "paypal" -> "PayPal";
            default -> payment;
        };
    }

    /** TYS metin kuralı: '<' '>' yok, uzunluk sınırı. */
    public static String clean(String value, int max) {
        if (value == null) {
            return null;
        }
        String cleaned = value.replace('<', '(').replace('>', ')').trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
    }

    /** Adres tek satır: sokak, posta kodu, şehir, ülke (255 karakter). */
    public static String address(Address address) {
        if (address == null) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (String part : new String[]{address.street(), address.street2(), address.postalCode(), address.city(), address.country()}) {
            if (part != null && !part.isBlank()) {
                parts.add(part.trim());
            }
        }
        return parts.isEmpty() ? null : clean(String.join(", ", parts), 250);
    }
}
