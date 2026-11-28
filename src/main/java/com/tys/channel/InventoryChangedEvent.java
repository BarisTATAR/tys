package com.tys.channel;

/**
 * İşletmenin oda doluluğu değişti (rezervasyon oluşturma, tarih/oda değişikliği, iptal, check-out, oda silme).
 * İşlem tamamlandıktan sonra kanal yöneticisine müsaitlik gönderimini tetikler.
 */
public record InventoryChangedEvent(Long companyId) {
}
