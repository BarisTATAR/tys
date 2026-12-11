package com.tys.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Mobil uygulama kurulumu: anlık bildirimlerin gideceği Expo push jetonu. Bir jeton tek işletmeye bağlıdır.
 * Uygulama girişte kaydeder, çıkışta siler (MobileDeviceController).
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(schema = "tys", name = "mobile_device",
        indexes = @Index(name = "idx_mobile_device_company", columnList = "company_id"))
public class MobileDevice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "push_token", length = 255, nullable = false, unique = true)
    private String pushToken;

    /** ios | android */
    @Column(name = "platform", length = 10, nullable = false)
    private String platform;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "last_seen_at", nullable = false)
    private LocalDateTime lastSeenAt;
}
