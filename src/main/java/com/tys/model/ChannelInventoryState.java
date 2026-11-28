package com.tys.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * HotelRunner'a en son başarıyla gönderilen müsaitlik (oda tipi + gün). HotelRunner kuralı gereği
 * yalnız değişen günler gönderilir; karşılaştırma bu tabloyla yapılır.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(schema = "tys", name = "channel_inventory_state",
        uniqueConstraints = @UniqueConstraint(name = "uk_channel_inventory_state", columnNames = {"company_id", "inv_code", "stay_date"}))
public class ChannelInventoryState {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "inv_code", length = 100, nullable = false)
    private String invCode;

    @Column(name = "stay_date", nullable = false)
    private LocalDate stayDate;

    @Column(name = "availability", nullable = false)
    private int availability;

    @Column(name = "pushed_at", nullable = false)
    private LocalDateTime pushedAt;
}
