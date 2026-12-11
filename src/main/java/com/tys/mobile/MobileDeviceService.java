package com.tys.mobile;

import com.tys.model.MobileDevice;
import com.tys.repository.MobileDeviceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Mobil uygulama kurulumlarının bildirim kaydı. */
@Service
@RequiredArgsConstructor
public class MobileDeviceService {

    /** Bir işletmede en çok bu kadar telefon; fazlası en uzun süredir görünmeyenden silinir. */
    static final int MAX_DEVICES_PER_COMPANY = 25;
    private static final Pattern EXPO_TOKEN = Pattern.compile("^Expo(nent)?PushToken\\[[A-Za-z0-9_-]{8,200}]$");
    private static final Set<String> PLATFORMS = Set.of("ios", "android");

    private final MobileDeviceRepository devices;

    /** Telefonu oturumdaki işletmeye bağlar. Jeton başka işletmedeyse bu işletmeye geçer. */
    @Transactional
    public void register(Long companyId, String token, String platform) {
        String cleanToken = token == null ? "" : token.trim();
        if (!EXPO_TOKEN.matcher(cleanToken).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Geçersiz bildirim jetonu.");
        }
        String cleanPlatform = platform == null ? "" : platform.trim().toLowerCase(Locale.ROOT);
        if (!PLATFORMS.contains(cleanPlatform)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Geçersiz platform.");
        }
        LocalDateTime now = LocalDateTime.now();
        MobileDevice device = devices.findByPushToken(cleanToken).orElseGet(() -> {
            MobileDevice created = new MobileDevice();
            created.setPushToken(cleanToken);
            created.setCreatedAt(now);
            return created;
        });
        device.setCompanyId(companyId);
        device.setPlatform(cleanPlatform);
        device.setLastSeenAt(now);
        devices.save(device);

        List<MobileDevice> all = devices.findByCompanyIdOrderByLastSeenAtDesc(companyId);
        if (all.size() > MAX_DEVICES_PER_COMPANY) {
            devices.deleteAll(all.subList(MAX_DEVICES_PER_COMPANY, all.size()));
        }
    }

    /** Çıkışta: yalnız oturumdaki işletmenin kaydı silinir. */
    @Transactional
    public void unregister(Long companyId, String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        devices.deleteByCompanyIdAndPushToken(companyId, token.trim());
    }
}
