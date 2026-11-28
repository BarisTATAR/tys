package com.tys.model;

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
 * HotelRunner istek/yanıt kaydı (HotelRunner destek talepleri bu kayıtları ister).
 * Token yazılmaz: yalnız yol saklanır, sorgu parametreleri saklanmaz. 30 günden eski kayıtlar silinir.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(schema = "tys", name = "channel_api_log")
public class ChannelApiLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id")
    private Long companyId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "operation", length = 40, nullable = false)
    private String operation;

    @Column(name = "http_method", length = 10)
    private String httpMethod;

    @Column(name = "path", length = 200)
    private String path;

    @Column(name = "status_code")
    private Integer statusCode;

    @Column(name = "success", nullable = false)
    private boolean success;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "request_body", columnDefinition = "text")
    private String requestBody;

    @Column(name = "response_body", columnDefinition = "text")
    private String responseBody;

    @Column(name = "error", length = 1000)
    private String error;
}
