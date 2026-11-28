package com.tys.model;

import com.tys.enums.ChannelReservationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Kanal yöneticisinden gelen rezervasyon kaydı. Aynı rezervasyon (hr_number) tekrar gelirse
 * yeni TYS rezervasyonu açılmaz; değişiklik/iptal mevcut kayda uygulanır.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(schema = "tys", name = "channel_reservation",
        uniqueConstraints = @UniqueConstraint(name = "uk_channel_reservation_company_hr", columnNames = {"company_id", "hr_number"}))
public class ChannelReservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "provider", length = 30, nullable = false)
    private String provider = ChannelConnection.HOTELRUNNER;

    /** HotelRunner rezervasyon kodu (ör. R377873409). */
    @Column(name = "hr_number", length = 60, nullable = false)
    private String hrNumber;

    /** Satış kanalındaki rezervasyon kodu (Expedia, Otelz, ETS …). */
    @Column(name = "provider_number", length = 100)
    private String providerNumber;

    @Column(name = "channel_code", length = 60)
    private String channelCode;

    @Column(name = "channel_display", length = 120)
    private String channelDisplay;

    /** HotelRunner durumu: reserved, confirmed, canceled. */
    @Column(name = "hr_state", length = 30)
    private String hrState;

    @Column(name = "guest_name", length = 200)
    private String guestName;

    @Column(name = "check_in")
    private LocalDate checkIn;

    @Column(name = "check_out")
    private LocalDate checkOut;

    @Column(name = "room_summary", length = 500)
    private String roomSummary;

    @Column(name = "total", precision = 14, scale = 2)
    private BigDecimal total;

    @Column(name = "currency", length = 10)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 30, nullable = false)
    private ChannelReservationStatus status;

    @Column(name = "message", length = 1000)
    private String message;

    /** Oluşturulan TYS rezervasyonu. */
    @Column(name = "reservation_id")
    private Long reservationId;

    /** Son teslim mesajının kimliği; HotelRunner'a teslim onayı bununla verilir. */
    @Column(name = "message_uid", length = 100)
    private String messageUid;

    @Column(name = "delivered", nullable = false)
    private boolean delivered;

    @Column(name = "delivered_at")
    private LocalDateTime deliveredAt;

    @Column(name = "hr_updated_at", length = 40)
    private String hrUpdatedAt;

    /** Son gelen rezervasyon verisi (JSON); "Yeniden işle" bununla yapılır. */
    @Column(name = "payload", columnDefinition = "text")
    private String payload;

    @Column(name = "received_at", nullable = false)
    private LocalDateTime receivedAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
