package com.tys.channel;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Kanal Yönetimi ekranı istek/yanıt yapıları. Token hiçbir yanıtta dönmez (yalnız tokenSet). */
public final class ChannelDtos {

    private ChannelDtos() {
    }

    public record Settings(
            String provider,
            String hrId,
            boolean tokenSet,
            boolean enabled,
            boolean pullReservations,
            boolean pushAvailability,
            boolean autoConfirm,
            int pollMinutes,
            int availabilityDays,
            LocalDateTime lastPullAt,
            Boolean lastPullOk,
            String lastPullMessage,
            LocalDateTime lastPushAt,
            Boolean lastPushOk,
            String lastPushMessage,
            String callbackUrl,
            String callbackPath,
            long needsAttention,
            int requestsToday,
            int dailyLimit,
            LocalDateTime roomTypesFetchedAt,
            int roomTypeCount,
            int mappedRooms) {
    }

    public record SettingsRequest(
            String hrId,
            String token,
            Boolean enabled,
            Boolean pullReservations,
            Boolean pushAvailability,
            Boolean autoConfirm,
            Integer pollMinutes,
            Integer availabilityDays) {
    }

    public record RoomType(
            String invCode,
            String name,
            Integer roomCapacity,
            Integer adultCapacity,
            boolean availabilityUpdate,
            boolean master,
            List<String> channelCodes) {
    }

    public record TysRoom(Long id, Integer number, Integer capacity, Integer floor) {
    }

    public record Mapping(String invCode, String invName, List<Long> roomIds) {
    }

    public record MappingView(List<RoomType> roomTypes, List<Mapping> mappings, List<TysRoom> rooms,
                              LocalDateTime roomTypesFetchedAt) {
    }

    public record MappingRequest(List<Mapping> mappings) {
    }

    public record ChannelReservationView(
            Long id,
            String hrNumber,
            String providerNumber,
            String channel,
            String guestName,
            LocalDate checkIn,
            LocalDate checkOut,
            String roomSummary,
            BigDecimal total,
            String currency,
            String hrState,
            String status,
            String statusLabel,
            String message,
            Long reservationId,
            boolean delivered,
            LocalDateTime receivedAt,
            LocalDateTime updatedAt) {
    }

    public record ApiLogView(Long id, LocalDateTime createdAt, String operation, String method, String path,
                             Integer statusCode, boolean success, Long durationMs, String error) {
    }

    public record Summary(boolean enabled, long needsAttention) {
    }

    public record ActionResult(String message, Settings settings) {
    }
}
