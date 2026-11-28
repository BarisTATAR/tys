package com.tys.channel.hotelrunner;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * HotelRunner REST API (App Manager, v2) veri yapıları.
 * Kaynak: https://developers.hotelrunner.com/custom-apps/rest-api — alan adları dokümandaki gibidir.
 * Bilinmeyen alanlar yok sayılır (HotelRunner yeni alan ekleyebilir).
 */
public final class HotelRunnerModels {

    private HotelRunnerModels() {
    }

    /** GET /api/v2/apps/rooms → rooms[] */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Room(
            String rateCode,
            String invCode,
            Boolean availabilityUpdate,
            String name,
            Integer roomCapacity,
            Integer adultCapacity,
            Boolean isMaster,
            List<String> channelCodes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoomList(List<Room> rooms) {
    }

    /** GET /api/v2/apps/reservations → reservations[] (ve anlık bildirim gövdesi). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Reservation(
            Long reservationId,
            String hrNumber,
            String providerNumber,
            String pmsNumber,
            String channel,
            String channelDisplay,
            String sourceDisplay,
            String state,
            Boolean modified,
            Integer totalGuests,
            Integer totalRooms,
            String guest,
            String firstname,
            String lastname,
            String country,
            String guestNationalId,
            Boolean guestIsCitizen,
            String cancelReason,
            String completedAt,
            String updatedAt,
            BigDecimal total,
            String currency,
            LocalDate checkinDate,
            LocalDate checkoutDate,
            String note,
            String payment,
            BigDecimal paidAmount,
            Boolean requiresResponse,
            List<String> nextStates,
            Address address,
            List<ReservationRoom> rooms,
            String messageUid) {

        public boolean isCanceled() {
            return "canceled".equalsIgnoreCase(state) || "cancelled".equalsIgnoreCase(state);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Address(
            String city,
            String state,
            String country,
            String countryCode,
            String phone,
            String email,
            String street,
            @JsonProperty("street_2") String street2,
            String postalCode) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ReservationRoom(
            Long id,
            String state,
            String code,
            String availabilityGroup,
            String rateCode,
            String invCode,
            Boolean nonRefundable,
            BigDecimal price,
            BigDecimal total,
            Integer nights,
            String mealPlan,
            String mealPlanPresentation,
            Integer totalGuest,
            Integer totalAdult,
            List<Integer> childAges,
            String name,
            LocalDate checkinDate,
            LocalDate checkoutDate) {

        public boolean isCanceled() {
            return "canceled".equalsIgnoreCase(state) || "cancelled".equalsIgnoreCase(state);
        }

        /** Müsaitlik grubu: inv_code; yoksa availability_group, o da yoksa code. */
        public String inventoryCode() {
            if (invCode != null && !invCode.isBlank()) {
                return invCode.trim();
            }
            if (availabilityGroup != null && !availabilityGroup.isBlank()) {
                return availabilityGroup.trim();
            }
            return code == null ? null : code.trim();
        }
    }

    /** Rezervasyon listesi sayfası; rezervasyonlar ham JSON olarak tutulur (yeniden işleme için saklanır). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ReservationPage(List<JsonNode> reservations, Integer count, Integer currentPage, Integer pages) {
    }

    /** PUT /api/v2/apps/rooms/daily gövdesi. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DailyUpdate(List<DailyRoom> rooms) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DailyRoom(@JsonProperty("inv_code") String invCode, List<DailyDate> dates) {
    }

    /** Müsaitlik dokümandaki örnekte metin olarak gönderilir ("4"). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DailyDate(String date, String availability) {
    }

    /** Oda güncelleme yanıtı: status = ok | try_again. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record UpdateResult(String status, String transactionId, JsonNode errors) {

        public boolean ok() {
            return "ok".equalsIgnoreCase(status);
        }
    }

    /** Durum yanıtı: {"status":"ok"} veya {"status":"error","message":"..."} */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatusResult(String status, String message) {

        public boolean ok() {
            return "ok".equalsIgnoreCase(status);
        }
    }
}
