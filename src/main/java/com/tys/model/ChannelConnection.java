package com.tys.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * İşletmenin kanal yöneticisi bağlantısı (HotelRunner). HR_ID ve TOKEN tesis başınadır;
 * token AES-GCM ile şifreli saklanır (SecretCipher) ve API yanıtlarında dönmez.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(schema = "tys", name = "channel_connection")
public class ChannelConnection {

    public static final String HOTELRUNNER = "HOTELRUNNER";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false, unique = true)
    private Long companyId;

    @Column(name = "provider", length = 30, nullable = false)
    private String provider = HOTELRUNNER;

    @Column(name = "hr_id", length = 50, unique = true)
    private String hrId;

    @JsonIgnore
    @Column(name = "token", length = 1000)
    private String token;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    /** HotelRunner'dan rezervasyonları al (çekme ve anlık bildirim). */
    @Column(name = "pull_reservations", nullable = false)
    private boolean pullReservations = true;

    /** TYS müsaitliğini HotelRunner'a gönder. */
    @Column(name = "push_availability", nullable = false)
    private boolean pushAvailability = true;

    /** Odası atanan rezervasyonu HotelRunner'da otomatik onayla (kanal izin veriyorsa). */
    @Column(name = "auto_confirm", nullable = false)
    private boolean autoConfirm = true;

    /** Rezervasyon çekme aralığı (dakika). HotelRunner günlük 250 istek sınırı nedeniyle en az 10. */
    @Column(name = "poll_minutes", nullable = false)
    private int pollMinutes = 15;

    /** Müsaitliğin gönderildiği gün sayısı (bugünden itibaren). */
    @Column(name = "availability_days", nullable = false)
    private int availabilityDays = 365;

    @Column(name = "last_pull_at")
    private LocalDateTime lastPullAt;

    @Column(name = "last_pull_ok")
    private Boolean lastPullOk;

    @Column(name = "last_pull_message", length = 1000)
    private String lastPullMessage;

    @Column(name = "last_push_at")
    private LocalDateTime lastPushAt;

    @Column(name = "last_push_ok")
    private Boolean lastPushOk;

    @Column(name = "last_push_message", length = 1000)
    private String lastPushMessage;

    /** Son okunan HotelRunner oda tipleri (JSON); her ekran açılışında istek harcanmasın diye saklanır. */
    @Column(name = "room_types_json", columnDefinition = "text")
    private String roomTypesJson;

    @Column(name = "room_types_fetched_at")
    private LocalDateTime roomTypesFetchedAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
