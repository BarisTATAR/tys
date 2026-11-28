package com.tys.channel;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tys.channel.ChannelDtos.RoomType;
import com.tys.channel.hotelrunner.HotelRunnerModels.Room;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * HotelRunner oda listesi oda tipi + fiyat planı satırlarıdır (ör. "HR:1" ve iade edilmez "NR:HR:1").
 * Müsaitlik inv_code bazında olduğu için satırlar inv_code'a göre birleştirilir.
 */
public final class HotelRunnerRoomTypes {

    private HotelRunnerRoomTypes() {
    }

    public static List<RoomType> group(List<Room> rooms) {
        Map<String, List<Room>> byInv = new LinkedHashMap<>();
        for (Room room : rooms) {
            if (room == null || room.invCode() == null || room.invCode().isBlank()) {
                continue;
            }
            byInv.computeIfAbsent(room.invCode().trim(), key -> new ArrayList<>()).add(room);
        }
        List<RoomType> types = new ArrayList<>();
        byInv.forEach((inv, rows) -> {
            Room main = rows.stream().filter(row -> inv.equals(row.rateCode())).findFirst().orElse(rows.get(0));
            boolean availabilityUpdate = rows.stream().anyMatch(row -> Boolean.TRUE.equals(row.availabilityUpdate()));
            boolean master = rows.stream().anyMatch(row -> Boolean.TRUE.equals(row.isMaster()));
            Set<String> channels = new LinkedHashSet<>();
            rows.forEach(row -> {
                if (row.channelCodes() != null) {
                    channels.addAll(row.channelCodes());
                }
            });
            types.add(new RoomType(inv,
                    ChannelReservationMapper.clean(main.name() == null ? inv : main.name(), 200),
                    main.roomCapacity(), main.adultCapacity(), availabilityUpdate, master, new ArrayList<>(channels)));
        });
        return types;
    }

    public static List<RoomType> parse(ObjectMapper objectMapper, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<RoomType>>() {
            });
        } catch (Exception ex) {
            return List.of();
        }
    }
}
