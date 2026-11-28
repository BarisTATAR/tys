package com.tys.channel;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tys.channel.ChannelDtos.ApiLogView;
import com.tys.channel.ChannelDtos.ChannelReservationView;
import com.tys.channel.ChannelDtos.Mapping;
import com.tys.channel.ChannelDtos.MappingView;
import com.tys.channel.ChannelDtos.RoomType;
import com.tys.channel.ChannelDtos.Settings;
import com.tys.channel.ChannelDtos.SettingsRequest;
import com.tys.channel.ChannelDtos.Summary;
import com.tys.channel.ChannelDtos.TysRoom;
import com.tys.channel.hotelrunner.HotelRunnerClient;
import com.tys.channel.hotelrunner.HotelRunnerModels.Room;
import com.tys.channel.hotelrunner.HotelRunnerRateLimiter;
import com.tys.enums.ChannelReservationStatus;
import com.tys.model.ChannelApiLog;
import com.tys.model.ChannelConnection;
import com.tys.model.ChannelReservation;
import com.tys.model.ChannelRoomMapping;
import com.tys.repository.ChannelApiLogRepository;
import com.tys.repository.ChannelConnectionRepository;
import com.tys.repository.ChannelInventoryStateRepository;
import com.tys.repository.ChannelReservationRepository;
import com.tys.repository.ChannelRoomMappingRepository;
import com.tys.repository.RoomRepository;
import com.tys.security.SecretCipher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Kanal Yönetimi ekranı: bağlantı ayarları, oda eşleme, gelen rezervasyonlar ve istek kayıtları. */
@Service
public class ChannelSettingsService {

    public static final String CALLBACK_PATH = "/public/hotelrunner/callback";
    private static final Pattern HR_ID = Pattern.compile("^[A-Za-z0-9_-]{1,50}$");
    private static final Set<Integer> POLL_OPTIONS = Set.of(10, 15, 30, 60);

    private final ChannelConnectionRepository connections;
    private final ChannelRoomMappingRepository mappings;
    private final ChannelReservationRepository channelReservations;
    private final ChannelInventoryStateRepository inventoryStates;
    private final ChannelApiLogRepository apiLogs;
    private final RoomRepository rooms;
    private final HotelRunnerClient client;
    private final HotelRunnerRateLimiter rateLimiter;
    private final ChannelSyncService syncService;
    private final SecretCipher secretCipher;
    private final ObjectMapper objectMapper;
    private final String publicApiBaseUrl;
    private final ApplicationEventPublisher events;

    public ChannelSettingsService(ChannelConnectionRepository connections,
                                  ChannelRoomMappingRepository mappings,
                                  ChannelReservationRepository channelReservations,
                                  ChannelInventoryStateRepository inventoryStates,
                                  ChannelApiLogRepository apiLogs,
                                  RoomRepository rooms,
                                  HotelRunnerClient client,
                                  HotelRunnerRateLimiter rateLimiter,
                                  ChannelSyncService syncService,
                                  SecretCipher secretCipher,
                                  ObjectMapper objectMapper,
                                  @Value("${app.public-api-base-url:}") String publicApiBaseUrl,
                                  ApplicationEventPublisher events) {
        this.connections = connections;
        this.mappings = mappings;
        this.channelReservations = channelReservations;
        this.inventoryStates = inventoryStates;
        this.apiLogs = apiLogs;
        this.rooms = rooms;
        this.client = client;
        this.rateLimiter = rateLimiter;
        this.syncService = syncService;
        this.secretCipher = secretCipher;
        this.objectMapper = objectMapper;
        this.publicApiBaseUrl = publicApiBaseUrl == null ? "" : publicApiBaseUrl.trim();
        this.events = events;
    }

    // ------------------------------------------------------------------ ayarlar

    @Transactional(readOnly = true)
    public Settings settings(Long companyId) {
        return toSettings(companyId, connections.findByCompanyId(companyId).orElse(null));
    }

    @Transactional
    public Settings save(Long companyId, SettingsRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Ayarlar gönderilmedi.");
        }
        ChannelConnection connection = connections.findByCompanyId(companyId).orElseGet(() -> {
            ChannelConnection created = new ChannelConnection();
            created.setCompanyId(companyId);
            return created;
        });
        String previousHrId = connection.getHrId();
        if (request.hrId() != null) {
            String hrId = request.hrId().trim();
            if (hrId.isEmpty()) {
                connection.setHrId(null);
            } else {
                if (!HR_ID.matcher(hrId).matches()) {
                    throw new IllegalArgumentException("HotelRunner ID yalnız harf, rakam, tire ve alt çizgi içerebilir (en fazla 50).");
                }
                connections.findByHrId(hrId).ifPresent(other -> {
                    if (!Objects.equals(other.getCompanyId(), companyId)) {
                        throw new IllegalArgumentException("Bu HotelRunner ID başka bir işletmede kayıtlı.");
                    }
                });
                connection.setHrId(hrId);
            }
        }
        if (request.token() != null && !request.token().isBlank()) {
            String token = request.token().trim();
            if (token.length() < 8 || token.length() > 200 || token.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException("Token 8–200 karakter olmalı ve boşluk içermemelidir.");
            }
            connection.setToken(secretCipher.encrypt(token));
        }
        if (request.pullReservations() != null) {
            connection.setPullReservations(request.pullReservations());
        }
        if (request.pushAvailability() != null) {
            connection.setPushAvailability(request.pushAvailability());
        }
        if (request.autoConfirm() != null) {
            connection.setAutoConfirm(request.autoConfirm());
        }
        if (request.pollMinutes() != null) {
            if (!POLL_OPTIONS.contains(request.pollMinutes())) {
                throw new IllegalArgumentException("Rezervasyon kontrol aralığı 10, 15, 30 veya 60 dakika olabilir (HotelRunner günlük istek sınırı).");
            }
            connection.setPollMinutes(request.pollMinutes());
        }
        if (request.availabilityDays() != null) {
            int days = request.availabilityDays();
            if (days < 30 || days > 730) {
                throw new IllegalArgumentException("Müsaitlik 30 ile 730 gün arası gönderilebilir.");
            }
            connection.setAvailabilityDays(days);
        }
        if (request.enabled() != null) {
            if (request.enabled() && !ChannelSyncService.hasCredentials(connection)) {
                throw new IllegalArgumentException("Bağlantıyı açmak için HotelRunner ID ve token girilmelidir.");
            }
            connection.setEnabled(request.enabled());
        }
        if (connection.isEnabled() && !ChannelSyncService.hasCredentials(connection)) {
            connection.setEnabled(false);
        }
        boolean propertyChanged = previousHrId != null && !Objects.equals(previousHrId, connection.getHrId());
        if (propertyChanged) {
            // Başka tesis: önceki tesise gönderilen müsaitlik ve oda tipleri geçersiz
            inventoryStates.deleteAllByCompanyId(companyId);
            connection.setRoomTypesJson(null);
            connection.setRoomTypesFetchedAt(null);
            connection.setLastPushAt(null);
            connection.setLastPushOk(null);
            connection.setLastPushMessage(null);
        }
        connection.setUpdatedAt(LocalDateTime.now());
        ChannelConnection saved = connections.save(connection);
        if (saved.isEnabled() && saved.isPushAvailability()) {
            events.publishEvent(new InventoryChangedEvent(companyId));
        }
        return toSettings(companyId, saved);
    }

    /** Bağlantıyı dener ve HotelRunner oda tiplerini okuyup saklar (1 istek). */
    public String testConnection(Long companyId) {
        ChannelConnection connection = connections.findByCompanyId(companyId)
                .orElseThrow(() -> new IllegalArgumentException("Önce HotelRunner ID ve token girip kaydedin."));
        if (!ChannelSyncService.hasCredentials(connection)) {
            throw new IllegalArgumentException("Önce HotelRunner ID ve token girip kaydedin.");
        }
        List<Room> hrRooms = client.getRooms(syncService.credentials(connection));
        List<RoomType> types = HotelRunnerRoomTypes.group(hrRooms);
        String json;
        try {
            json = objectMapper.writeValueAsString(types);
        } catch (Exception ex) {
            throw new IllegalStateException("Oda tipleri saklanamadı.");
        }
        storeRoomTypes(connection.getId(), json);
        long sellable = types.stream().filter(type -> !type.master()).count();
        return "Bağlantı başarılı: HotelRunner'da " + sellable + " oda tipi bulundu.";
    }

    private void storeRoomTypes(Long connectionId, String json) {
        connections.findById(connectionId).ifPresent(stored -> {
            stored.setRoomTypesJson(json);
            stored.setRoomTypesFetchedAt(LocalDateTime.now());
            connections.save(stored);
        });
    }

    // ------------------------------------------------------------------ oda eşleme

    @Transactional(readOnly = true)
    public MappingView mapping(Long companyId) {
        ChannelConnection connection = connections.findByCompanyId(companyId).orElse(null);
        List<RoomType> types = connection == null ? List.of() : HotelRunnerRoomTypes.parse(objectMapper, connection.getRoomTypesJson());
        List<TysRoom> tysRooms = rooms.findAllByCompanyIdOrdered(companyId).stream()
                .map(room -> new TysRoom(room.getId(), room.getNumber(), room.getCapacity(), room.getFloor()))
                .toList();
        Set<Long> existing = new HashSet<>();
        tysRooms.forEach(room -> existing.add(room.id()));
        Map<String, Mapping> byInv = new LinkedHashMap<>();
        for (ChannelRoomMapping mapping : mappings.findAllByCompanyIdOrderByInvCodeAscIdAsc(companyId)) {
            if (!existing.contains(mapping.getRoomId())) {
                continue;
            }
            Mapping current = byInv.get(mapping.getInvCode());
            List<Long> ids = current == null ? new ArrayList<>() : new ArrayList<>(current.roomIds());
            ids.add(mapping.getRoomId());
            byInv.put(mapping.getInvCode(), new Mapping(mapping.getInvCode(), mapping.getInvName(), ids));
        }
        return new MappingView(types, new ArrayList<>(byInv.values()), tysRooms,
                connection == null ? null : connection.getRoomTypesFetchedAt());
    }

    @Transactional
    public MappingView saveMapping(Long companyId, List<Mapping> requested) {
        ChannelConnection connection = connections.findByCompanyId(companyId)
                .orElseThrow(() -> new IllegalArgumentException("Önce HotelRunner bağlantısını kaydedin."));
        List<RoomType> types = HotelRunnerRoomTypes.parse(objectMapper, connection.getRoomTypesJson());
        Map<String, RoomType> typeByInv = new HashMap<>();
        types.forEach(type -> typeByInv.put(type.invCode(), type));
        Map<Long, Integer> companyRooms = new HashMap<>();
        rooms.findAllByCompanyIdOrdered(companyId).forEach(room -> companyRooms.put(room.getId(), room.getNumber()));
        Map<Long, String> roomToInv = new HashMap<>();
        List<ChannelRoomMapping> toSave = new ArrayList<>();
        for (Mapping mapping : requested == null ? List.<Mapping>of() : requested) {
            if (mapping == null || mapping.roomIds() == null || mapping.roomIds().isEmpty()) {
                continue;
            }
            String inv = mapping.invCode() == null ? "" : mapping.invCode().trim();
            if (inv.isEmpty() || inv.length() > 100) {
                throw new IllegalArgumentException("Oda tipi kodu geçersiz.");
            }
            RoomType type = typeByInv.get(inv);
            if (!typeByInv.isEmpty() && type == null) {
                throw new IllegalArgumentException("HotelRunner'da olmayan oda tipi: " + inv + ". Oda tiplerini yenileyin.");
            }
            if (type != null && type.master()) {
                throw new IllegalArgumentException("\"" + type.name() + "\" HotelRunner'ın eşleşmeyen rezervasyonlar için varsayılan tipidir, odaya bağlanamaz.");
            }
            for (Long roomId : new HashSet<>(mapping.roomIds())) {
                Integer number = companyRooms.get(roomId);
                if (number == null) {
                    throw new IllegalArgumentException("Oda bulunamadı.");
                }
                String other = roomToInv.putIfAbsent(roomId, inv);
                if (other != null && !other.equals(inv)) {
                    throw new IllegalArgumentException("Oda " + number + " birden fazla oda tipine bağlanamaz.");
                }
                ChannelRoomMapping entity = new ChannelRoomMapping();
                entity.setCompanyId(companyId);
                entity.setInvCode(inv);
                String name = type != null ? type.name() : mapping.invName();
                entity.setInvName(ChannelReservationMapper.clean(name, 200));
                entity.setRoomId(roomId);
                toSave.add(entity);
            }
        }
        mappings.deleteAllByCompanyId(companyId);
        mappings.flush();
        mappings.saveAll(toSave);
        // Müsaitlik işlem tamamlandıktan sonra gönderilir (InventoryChangedEvent, AFTER_COMMIT)
        events.publishEvent(new InventoryChangedEvent(companyId));
        return mapping(companyId);
    }

    // ------------------------------------------------------------------ gelen rezervasyonlar ve kayıtlar

    @Transactional(readOnly = true)
    public List<ChannelReservationView> reservations(Long companyId) {
        return channelReservations.findAllByCompanyIdOrderByUpdatedAtDesc(companyId, PageRequest.of(0, 200)).stream()
                .map(ChannelSettingsService::toView)
                .toList();
    }

    public ChannelReservationView retry(Long companyId, Long id) {
        return toView(syncService.retry(companyId, id));
    }

    @Transactional
    public ChannelReservationView resolve(Long companyId, Long id) {
        ChannelReservation record = channelReservations.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Kanal rezervasyonu bulunamadı."));
        if (record.getStatus() != ChannelReservationStatus.NEEDS_ATTENTION && record.getStatus() != ChannelReservationStatus.ERROR) {
            throw new IllegalArgumentException("Yalnız \"İlgilenilmeli\" veya \"Hata\" durumundaki kayıt elle çözüldü olarak işaretlenebilir.");
        }
        record.setStatus(ChannelReservationStatus.RESOLVED);
        String base = record.getMessage() == null ? "" : record.getMessage() + " ";
        record.setMessage(ChannelReservationMapper.clean(base + "Elle çözüldü olarak işaretlendi.", 1000));
        record.setUpdatedAt(LocalDateTime.now());
        return toView(channelReservations.save(record));
    }

    @Transactional(readOnly = true)
    public List<ApiLogView> apiLogs(Long companyId) {
        return apiLogs.findAllByCompanyIdOrderByIdDesc(companyId, PageRequest.of(0, 50)).stream()
                .map(ChannelSettingsService::toView)
                .toList();
    }

    @Transactional(readOnly = true)
    public Summary summary(Long companyId) {
        ChannelConnection connection = connections.findByCompanyId(companyId).orElse(null);
        long attention = channelReservations.countByCompanyIdAndStatus(companyId, ChannelReservationStatus.NEEDS_ATTENTION)
                + channelReservations.countByCompanyIdAndStatus(companyId, ChannelReservationStatus.ERROR);
        return new Summary(connection != null && connection.isEnabled(), attention);
    }

    // ------------------------------------------------------------------ dönüşümler

    private Settings toSettings(Long companyId, ChannelConnection connection) {
        long attention = channelReservations.countByCompanyIdAndStatus(companyId, ChannelReservationStatus.NEEDS_ATTENTION)
                + channelReservations.countByCompanyIdAndStatus(companyId, ChannelReservationStatus.ERROR);
        String callbackUrl = publicApiBaseUrl.isEmpty() ? null : publicApiBaseUrl.replaceAll("/+$", "") + CALLBACK_PATH;
        if (connection == null) {
            ChannelConnection defaults = new ChannelConnection();
            return new Settings(ChannelConnection.HOTELRUNNER, null, false, false, defaults.isPullReservations(),
                    defaults.isPushAvailability(), defaults.isAutoConfirm(), defaults.getPollMinutes(),
                    defaults.getAvailabilityDays(), null, null, null, null, null, null, callbackUrl, CALLBACK_PATH,
                    attention, 0, rateLimiter.dailyLimit(), null, 0, 0);
        }
        List<RoomType> types = HotelRunnerRoomTypes.parse(objectMapper, connection.getRoomTypesJson());
        int mapped = mappings.findAllByCompanyIdOrderByInvCodeAscIdAsc(companyId).size();
        return new Settings(connection.getProvider(), connection.getHrId(),
                connection.getToken() != null && !connection.getToken().isBlank(),
                connection.isEnabled(), connection.isPullReservations(), connection.isPushAvailability(),
                connection.isAutoConfirm(), connection.getPollMinutes(), connection.getAvailabilityDays(),
                connection.getLastPullAt(), connection.getLastPullOk(), connection.getLastPullMessage(),
                connection.getLastPushAt(), connection.getLastPushOk(), connection.getLastPushMessage(),
                callbackUrl, CALLBACK_PATH, attention,
                connection.getHrId() == null ? 0 : rateLimiter.usedToday(connection.getHrId()),
                rateLimiter.dailyLimit(), connection.getRoomTypesFetchedAt(),
                (int) types.stream().filter(type -> !type.master()).count(), mapped);
    }

    static ChannelReservationView toView(ChannelReservation record) {
        return new ChannelReservationView(record.getId(), record.getHrNumber(), record.getProviderNumber(),
                record.getChannelDisplay() != null ? record.getChannelDisplay() : record.getChannelCode(),
                record.getGuestName(), record.getCheckIn(), record.getCheckOut(), record.getRoomSummary(),
                record.getTotal(), record.getCurrency(), record.getHrState(),
                record.getStatus() == null ? null : record.getStatus().name(),
                record.getStatus() == null ? null : record.getStatus().getLabel(),
                record.getMessage(), record.getReservationId(), record.isDelivered(),
                record.getReceivedAt(), record.getUpdatedAt());
    }

    static ApiLogView toView(ChannelApiLog log) {
        return new ApiLogView(log.getId(), log.getCreatedAt(), log.getOperation(), log.getHttpMethod(), log.getPath(),
                log.getStatusCode(), log.isSuccess(), log.getDurationMs(), log.getError());
    }
}
