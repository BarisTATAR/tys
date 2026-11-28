package com.tys.enums;

/** Kanal yöneticisinden (HotelRunner) gelen rezervasyonun TYS'deki işlenme durumu. */
public enum ChannelReservationStatus {
    /** TYS rezervasyonu oluşturuldu veya güncellendi. */
    PROCESSED("İşlendi"),
    /** Otomatik işlenemedi (oda eşlemesi yok, müsait oda yok, check-in yapılmış vb.); işletme ilgilenmeli. */
    NEEDS_ATTENTION("İlgilenilmeli"),
    /** Kanal rezervasyonu iptal etti; TYS rezervasyonu iptal edildi (varsa). */
    CANCELLED("İptal"),
    /** Geçici hata (veritabanı vb.); teslim onayı verilmedi, HotelRunner yeniden gönderir. */
    ERROR("Hata"),
    /** İşletme elle çözdü. */
    RESOLVED("Elle çözüldü");

    private final String label;

    ChannelReservationStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
