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

/**
 * HotelRunner oda tipi (inv_code) → TYS odası. Bir oda yalnız bir oda tipine bağlanabilir;
 * bir oda tipinin müsaitliği ona bağlı boş oda sayısıdır.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(schema = "tys", name = "channel_room_mapping")
public class ChannelRoomMapping {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "inv_code", length = 100, nullable = false)
    private String invCode;

    @Column(name = "inv_name", length = 200)
    private String invName;

    @Column(name = "room_id", nullable = false, unique = true)
    private Long roomId;
}
