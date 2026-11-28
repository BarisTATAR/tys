package com.tys.channel.hotelrunner;

/**
 * HotelRunner isteği başarısız. {@code retryable} true ise (bağlantı, 5xx, istek sınırı) sonraki eşitlemede yeniden denenir.
 * Mesaj kullanıcıya gösterilir; token içermez.
 */
public class HotelRunnerException extends RuntimeException {

    private final boolean retryable;
    private final Integer statusCode;

    public HotelRunnerException(String message, boolean retryable, Integer statusCode) {
        super(message);
        this.retryable = retryable;
        this.statusCode = statusCode;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public Integer getStatusCode() {
        return statusCode;
    }

    /** HotelRunner istek sınırı (dakikada 5, günde 250 istek / tesis) doldu; istek gönderilmedi. */
    public static class RateLimited extends HotelRunnerException {
        public RateLimited(String message) {
            super(message, true, null);
        }
    }
}
