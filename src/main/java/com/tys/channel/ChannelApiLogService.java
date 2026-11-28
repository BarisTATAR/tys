package com.tys.channel;

import com.tys.model.ChannelApiLog;
import com.tys.repository.ChannelApiLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** HotelRunner istek kayıtları ayrı işlemde yazılır: eşitleme geri alınsa da kayıt kalır. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChannelApiLogService {

    static final int MAX_BODY = 4000;

    private final ChannelApiLogRepository repository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Long companyId, String operation, String method, String path, Integer statusCode,
                       boolean success, long durationMs, String requestBody, String responseBody, String error) {
        try {
            ChannelApiLog entry = new ChannelApiLog();
            entry.setCompanyId(companyId);
            entry.setCreatedAt(LocalDateTime.now());
            entry.setOperation(operation);
            entry.setHttpMethod(method);
            entry.setPath(truncate(path, 200));
            entry.setStatusCode(statusCode);
            entry.setSuccess(success);
            entry.setDurationMs(durationMs);
            entry.setRequestBody(truncate(requestBody, MAX_BODY));
            entry.setResponseBody(truncate(responseBody, MAX_BODY));
            entry.setError(truncate(error, 1000));
            repository.save(entry);
        } catch (RuntimeException ex) {
            // Kayıt yazılamadı diye eşitleme durmaz
            log.warn("HotelRunner istek kaydı yazılamadı: {}", ex.getMessage());
        }
    }

    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
