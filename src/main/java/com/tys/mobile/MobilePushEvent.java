package com.tys.mobile;

/**
 * İşletmenin mobil uygulamalarına gidecek anlık bildirim. İşlem (transaction) tamamlanınca
 * PushNotificationService arka planda gönderir; işlem geri alınırsa gönderilmez.
 *
 * @param path bildirime dokununca açılacak TYS sayfası (ör. /rezervasyonlar)
 */
public record MobilePushEvent(Long companyId, String title, String body, String path) {
}
