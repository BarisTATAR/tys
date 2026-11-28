package com.tys.channel;

import com.tys.channel.hotelrunner.HotelRunnerModels.DailyDate;
import com.tys.channel.hotelrunner.HotelRunnerModels.DailyRoom;
import com.tys.channel.hotelrunner.HotelRunnerModels.DailyUpdate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Oda tipi (HotelRunner inv_code) bazında gecelik müsaitlik: tipe bağlı oda sayısı − o gece dolu olanlar.
 * Doluluk kuralı TYS müsaitlik sorgusuyla aynıdır: giriş gecesinden çıkış gününe kadar (çıkış günü boş);
 * aynı gün giriş-çıkış (günübirlik) giriş gecesini doldurur. Check-out yapılmış ve iptal edilmiş
 * rezervasyonlar çağıran tarafından hariç tutulur.
 */
public final class AvailabilityCalculator {

    /** HotelRunner günlük güncelleme isteği başına en fazla gün kaydı. */
    public static final int MAX_DATES_PER_REQUEST = 90;

    public record Stay(Long roomId, LocalDate checkIn, LocalDate checkOut) {
    }

    public record Change(String invCode, LocalDate date, int availability) {
    }

    private AvailabilityCalculator() {
    }

    /** @return inv_code → (gün → müsait oda sayısı), [from, from+days) aralığında */
    public static Map<String, Map<LocalDate, Integer>> compute(
            Map<String, Set<Long>> roomsByInvCode, Collection<Stay> stays, LocalDate from, int days) {
        LocalDate until = from.plusDays(days);
        Map<LocalDate, Set<Long>> occupied = new HashMap<>();
        for (Stay stay : stays) {
            if (stay == null || stay.roomId() == null || stay.checkIn() == null || stay.checkOut() == null
                    || stay.checkOut().isBefore(stay.checkIn())) {
                continue;
            }
            LocalDate end = stay.checkOut().isAfter(stay.checkIn()) ? stay.checkOut() : stay.checkIn().plusDays(1);
            LocalDate day = stay.checkIn().isBefore(from) ? from : stay.checkIn();
            while (day.isBefore(end) && day.isBefore(until)) {
                occupied.computeIfAbsent(day, key -> new HashSet<>()).add(stay.roomId());
                day = day.plusDays(1);
            }
        }
        Map<String, Map<LocalDate, Integer>> result = new TreeMap<>();
        for (Map.Entry<String, Set<Long>> entry : roomsByInvCode.entrySet()) {
            Set<Long> rooms = entry.getValue();
            Map<LocalDate, Integer> perDay = new TreeMap<>();
            for (LocalDate day = from; day.isBefore(until); day = day.plusDays(1)) {
                Set<Long> taken = occupied.getOrDefault(day, Set.of());
                int free = 0;
                for (Long roomId : rooms) {
                    if (!taken.contains(roomId)) {
                        free++;
                    }
                }
                perDay.put(day, free);
            }
            result.put(entry.getKey(), perDay);
        }
        return result;
    }

    /**
     * Gönderilmesi gereken değişiklikler: hesaplanan değer son gönderilenden farklı veya hiç gönderilmemiş.
     * Eşlemesi kaldırılan oda tipleri için daha önce gönderilmiş günler 0'a çekilir (fazla satış olmasın).
     */
    public static List<Change> diff(Map<String, Map<LocalDate, Integer>> computed,
                                    Map<String, Map<LocalDate, Integer>> previous,
                                    LocalDate from, int days) {
        LocalDate until = from.plusDays(days);
        List<Change> changes = new ArrayList<>();
        for (Map.Entry<String, Map<LocalDate, Integer>> entry : computed.entrySet()) {
            Map<LocalDate, Integer> sent = previous.getOrDefault(entry.getKey(), Map.of());
            for (Map.Entry<LocalDate, Integer> day : entry.getValue().entrySet()) {
                Integer last = sent.get(day.getKey());
                if (last == null || last.intValue() != day.getValue()) {
                    changes.add(new Change(entry.getKey(), day.getKey(), day.getValue()));
                }
            }
        }
        for (Map.Entry<String, Map<LocalDate, Integer>> entry : new TreeMap<>(previous).entrySet()) {
            if (computed.containsKey(entry.getKey())) {
                continue;
            }
            for (Map.Entry<LocalDate, Integer> day : new TreeMap<>(entry.getValue()).entrySet()) {
                LocalDate date = day.getKey();
                if (!date.isBefore(from) && date.isBefore(until) && day.getValue() != 0) {
                    changes.add(new Change(entry.getKey(), date, 0));
                }
            }
        }
        return changes;
    }

    /** Değişiklikleri HotelRunner günlük güncelleme isteklerine böler (istek başına en fazla 90 gün kaydı). */
    public static List<List<Change>> chunk(List<Change> changes, int maxPerRequest) {
        List<List<Change>> chunks = new ArrayList<>();
        List<Change> current = new ArrayList<>();
        for (Change change : changes) {
            current.add(change);
            if (current.size() >= maxPerRequest) {
                chunks.add(current);
                current = new ArrayList<>();
            }
        }
        if (!current.isEmpty()) {
            chunks.add(current);
        }
        return chunks;
    }

    public static DailyUpdate toRequest(List<Change> chunk) {
        Map<String, List<DailyDate>> byInv = new LinkedHashMap<>();
        for (Change change : chunk) {
            byInv.computeIfAbsent(change.invCode(), key -> new ArrayList<>())
                    .add(new DailyDate(change.date().toString(), String.valueOf(change.availability())));
        }
        List<DailyRoom> rooms = new ArrayList<>();
        byInv.forEach((inv, dates) -> rooms.add(new DailyRoom(inv, dates)));
        return new DailyUpdate(rooms);
    }

    /** inv_code listesi (kayıt için). */
    public static Set<String> invCodes(List<Change> chunk) {
        Set<String> codes = new TreeSet<>();
        chunk.forEach(change -> codes.add(change.invCode()));
        return codes;
    }
}
