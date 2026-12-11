package com.tys.channel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tys.channel.ChannelDtos.RoomType;
import com.tys.channel.ChannelReservationImporter.ImportResult;
import com.tys.channel.hotelrunner.HotelRunnerClient;
import com.tys.channel.hotelrunner.HotelRunnerClient.Credentials;
import com.tys.channel.hotelrunner.HotelRunnerException;
import com.tys.channel.hotelrunner.HotelRunnerModels.ReservationPage;
import com.tys.channel.hotelrunner.HotelRunnerModels.UpdateResult;
import com.tys.enums.ChannelReservationStatus;
import com.tys.mobile.MobilePushTexts;
import com.tys.model.ChannelConnection;
import com.tys.model.ChannelInventoryState;
import com.tys.model.ChannelReservation;
import com.tys.model.ChannelRoomMapping;
import com.tys.model.Reservation;
import com.tys.model.Room;
import com.tys.repository.ChannelApiLogRepository;
import com.tys.repository.ChannelConnectionRepository;
import com.tys.repository.ChannelInventoryStateRepository;
import com.tys.repository.ChannelReservationRepository;
import com.tys.repository.ChannelRoomMappingRepository;
import com.tys.repository.ReservationRepository;
import com.tys.repository.RoomRepository;
import com.tys.security.SecretCipher;
import com.tys.util.ReservationDateUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * HotelRunner çift yönlü eşitleme:
 * <ul>
 *   <li>Rezervasyon alma: zamanlanmış çekme (işletmenin seçtiği aralıkta), HotelRunner anlık bildirimi
 *       (/public/hotelrunner/callback) ve "Şimdi eşitle". Her rezervasyon işlendikten sonra teslim onayı verilir.</li>
 *   <li>Müsaitlik gönderme: rezervasyon değişikliği tamamlanınca hemen, ayrıca her dakika güvenlik taraması.
 *       Yalnız son gönderilenden farklı günler gönderilir (HotelRunner kuralı).</li>
 * </ul>
 * Aynı işletme için işlemler kilitle sıraya alınır (aynı rezervasyon çekme ve bildirimle aynı anda gelirse iki kez işlenmez).
 */
@Slf4j
@Service
public class ChannelSyncService {

    public record PullSummary(boolean ok, int received, int created, int updated, int cancelled, int attention,
                              int errors, int acknowledged, String message) {
    }

    public record PushSummary(boolean ok, int changes, int sent, String message) {
    }

    /** Bildirim isteği doğrulanamadı (bilinmeyen HR ID veya yanlış token). */
    public static class CallbackRejected extends RuntimeException {
        private final int status;

        public CallbackRejected(int status, String message) {
            super(message);
            this.status = status;
        }

        public int getStatus() {
            return status;
        }
    }

    static final int PAGE_SIZE = 20;
    static final int MAX_PAGES_PER_PULL = 5;
    static final int MIN_POLL_MINUTES = 10;
    /** Aynı işletmeye senkron hatası bildirimi en sık bu aralıkla gider. */
    static final long SYNC_FAILURE_NOTICE_MS = TimeUnit.HOURS.toMillis(2);

    private final ChannelConnectionRepository connections;
    private final ChannelInventoryStateRepository inventoryStates;
    private final ChannelRoomMappingRepository mappings;
    private final ChannelReservationRepository channelReservations;
    private final ChannelApiLogRepository apiLogs;
    private final ReservationRepository reservations;
    private final RoomRepository rooms;
    private final ChannelReservationImporter importer;
    private final HotelRunnerClient client;
    private final SecretCipher secretCipher;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;
    private final boolean schedulerEnabled;
    private final ApplicationEventPublisher events;

    private final ConcurrentHashMap<Long, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Set<Long> pendingPush = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, Long> lastFailureNotice = new ConcurrentHashMap<>();

    public ChannelSyncService(ChannelConnectionRepository connections,
                              ChannelInventoryStateRepository inventoryStates,
                              ChannelRoomMappingRepository mappings,
                              ChannelReservationRepository channelReservations,
                              ChannelApiLogRepository apiLogs,
                              ReservationRepository reservations,
                              RoomRepository rooms,
                              ChannelReservationImporter importer,
                              HotelRunnerClient client,
                              SecretCipher secretCipher,
                              ObjectMapper objectMapper,
                              PlatformTransactionManager transactionManager,
                              @Value("${hotelrunner.scheduler-enabled:true}") boolean schedulerEnabled,
                              ApplicationEventPublisher events) {
        this.connections = connections;
        this.inventoryStates = inventoryStates;
        this.mappings = mappings;
        this.channelReservations = channelReservations;
        this.apiLogs = apiLogs;
        this.reservations = reservations;
        this.rooms = rooms;
        this.importer = importer;
        this.client = client;
        this.secretCipher = secretCipher;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
        this.schedulerEnabled = schedulerEnabled;
        this.events = events;
    }

    // ------------------------------------------------------------------ zamanlanmış işler

    @Scheduled(fixedDelayString = "${hotelrunner.scheduler-delay-ms:60000}",
            initialDelayString = "${hotelrunner.scheduler-initial-delay-ms:30000}")
    public void scheduledTick() {
        if (!schedulerEnabled) {
            return;
        }
        for (ChannelConnection connection : connections.findAllByEnabledTrue()) {
            Long companyId = connection.getCompanyId();
            ReentrantLock lock = lock(companyId);
            if (!lock.tryLock()) {
                continue;
            }
            try {
                ChannelConnection fresh = connections.findById(connection.getId()).orElse(null);
                if (fresh == null || !fresh.isEnabled()) {
                    continue;
                }
                if (fresh.isPullReservations() && pullDue(fresh)) {
                    pullLocked(fresh);
                    fresh = connections.findById(connection.getId()).orElse(fresh);
                }
                if (fresh.isPushAvailability()) {
                    pendingPush.remove(companyId);
                    pushLocked(fresh);
                }
            } catch (RuntimeException ex) {
                log.warn("HotelRunner eşitlemesi başarısız (işletme {}): {}", companyId, ex.getMessage());
            } finally {
                lock.unlock();
            }
        }
    }

    /** Eski istek kayıtları (30 gün) ve geçmiş günlerin müsaitlik kayıtları silinir. */
    @Scheduled(cron = "${hotelrunner.cleanup-cron:0 15 4 * * *}")
    public void cleanup() {
        tx.executeWithoutResult(status -> {
            apiLogs.deleteAllByCreatedAtBefore(LocalDateTime.now().minusDays(30));
            inventoryStates.deleteAllByStayDateBefore(LocalDate.now().minusDays(1));
        });
    }

    private boolean pullDue(ChannelConnection connection) {
        if (connection.getLastPullAt() == null) {
            return true;
        }
        int minutes = Math.max(MIN_POLL_MINUTES, connection.getPollMinutes());
        return !connection.getLastPullAt().plusMinutes(minutes).minusSeconds(20).isAfter(LocalDateTime.now());
    }

    // ------------------------------------------------------------------ müsaitlik tetikleme

    /** Rezervasyon işlemi tamamlanınca müsaitlik hemen gönderilir (işletme kilitliyse kilidi tutan iş gönderir). */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onInventoryChanged(InventoryChangedEvent event) {
        requestPush(event.companyId());
    }

    @Async
    public void requestPushAsync(Long companyId) {
        requestPush(companyId);
    }

    void requestPush(Long companyId) {
        if (companyId == null) {
            return;
        }
        ChannelConnection connection = connections.findByCompanyId(companyId).orElse(null);
        if (connection == null || !connection.isEnabled() || !connection.isPushAvailability()) {
            return;
        }
        pendingPush.add(companyId);
        ReentrantLock lock = lock(companyId);
        if (!lock.tryLock()) {
            return;
        }
        try {
            drainPendingPush(companyId);
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ ekrandan tetiklenen işler

    /** "Şimdi eşitle": rezervasyonları çek, sonra müsaitliği gönder. */
    public String syncNow(Long companyId) {
        return withLock(companyId, () -> {
            ChannelConnection connection = requireActive(companyId);
            List<String> parts = new ArrayList<>();
            if (connection.isPullReservations()) {
                parts.add(pullLocked(connection).message());
                connection = connections.findById(connection.getId()).orElse(connection);
            }
            if (connection.isPushAvailability()) {
                pendingPush.remove(companyId);
                parts.add(pushLocked(connection).message());
            }
            if (parts.isEmpty()) {
                return "Rezervasyon alma ve müsaitlik gönderme kapalı.";
            }
            return String.join(" ", parts);
        });
    }

    /** Tüm günlerin müsaitliğini yeniden gönderir (ilk bağlantı, HotelRunner'da elle değişiklik yapıldıysa). */
    public String fullRefresh(Long companyId) {
        return withLock(companyId, () -> {
            ChannelConnection connection = requireActive(companyId);
            if (!connection.isPushAvailability()) {
                throw new IllegalArgumentException("Müsaitlik gönderme kapalı.");
            }
            tx.executeWithoutResult(status -> inventoryStates.deleteAllByCompanyId(companyId));
            pendingPush.remove(companyId);
            return pushLocked(connection).message();
        });
    }

    /** "Yeniden işle": saklanan son veriyle rezervasyonu yeniden işler (ör. oda eşlemesi sonradan yapıldı). */
    public ChannelReservation retry(Long companyId, Long channelReservationId) {
        return withLock(companyId, () -> {
            ChannelReservation record = channelReservations.findByIdAndCompanyId(channelReservationId, companyId)
                    .orElseThrow(() -> new IllegalArgumentException("Kanal rezervasyonu bulunamadı."));
            if (record.getPayload() == null || record.getPayload().isBlank()) {
                throw new IllegalArgumentException("Bu kayıt için saklanmış rezervasyon verisi yok.");
            }
            JsonNode raw;
            try {
                raw = objectMapper.readTree(record.getPayload());
            } catch (Exception ex) {
                throw new IllegalArgumentException("Saklanan rezervasyon verisi okunamadı.");
            }
            ImportResult result = importer.handle(companyId, raw, true);
            ChannelConnection connection = connections.findByCompanyId(companyId).orElse(null);
            if (connection != null && connection.isEnabled() && hasCredentials(connection)) {
                Credentials credentials = credentials(connection);
                if (result.confirmable() && connection.isAutoConfirm()) {
                    confirmOnHotelRunner(credentials, result.record());
                }
                try {
                    acknowledge(credentials, result);
                } catch (HotelRunnerException ex) {
                    // Rezervasyon işlendi; teslim onayı bir sonraki çekmede yeniden denenir
                    log.warn("HotelRunner teslim onayı verilemedi ({}): {}", result.record().getHrNumber(), ex.getMessage());
                }
            }
            return channelReservations.findById(result.record().getId()).orElse(result.record());
        });
    }

    /** HotelRunner anlık bildirimi: token doğrulanır, rezervasyonlar işlenir ve teslim onayı verilir. */
    public PullSummary handleCallback(String hrId, String token, String data) {
        if (hrId == null || hrId.isBlank() || token == null || token.isBlank()) {
            throw new CallbackRejected(401, "unauthorized");
        }
        ChannelConnection connection = connections.findByHrId(hrId.trim()).orElse(null);
        if (connection == null || !hasCredentials(connection) || !tokenMatches(connection, token)) {
            throw new CallbackRejected(401, "unauthorized");
        }
        if (!connection.isEnabled() || !connection.isPullReservations()) {
            throw new CallbackRejected(503, "integration disabled");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(data == null ? "" : data);
        } catch (Exception ex) {
            throw new CallbackRejected(400, "invalid data");
        }
        JsonNode list = root == null ? null : root.get("reservations");
        if (list == null || !list.isArray()) {
            throw new CallbackRejected(400, "invalid data");
        }
        List<JsonNode> items = new ArrayList<>();
        list.forEach(items::add);
        Long companyId = connection.getCompanyId();
        return withLock(companyId, () -> {
            ChannelConnection fresh = connections.findById(connection.getId()).orElse(connection);
            Counters counters = new Counters();
            processAll(fresh, credentials(fresh), items, counters);
            String message = "Anlık bildirim: " + counters.describe();
            PullSummary summary = counters.summary(true, message);
            recordPull(fresh.getId(), true, message);
            return summary;
        });
    }

    // ------------------------------------------------------------------ çekme

    PullSummary pullLocked(ChannelConnection connection) {
        Counters counters = new Counters();
        boolean ok = true;
        boolean alert = false;
        String failure = null;
        try {
            Credentials credentials = credentials(connection);
            for (int page = 0; page < MAX_PAGES_PER_PULL; page++) {
                ReservationPage result = client.getUndeliveredReservations(credentials, PAGE_SIZE);
                List<JsonNode> items = result.reservations();
                if (items == null || items.isEmpty()) {
                    break;
                }
                int acknowledged = processAll(connection, credentials, items, counters);
                // Teslim onayı verilemezse aynı rezervasyonlar tekrar gelir: döngüye girmemek için durulur
                if (acknowledged == 0 || items.size() < PAGE_SIZE) {
                    break;
                }
            }
        } catch (HotelRunnerException ex) {
            ok = false;
            failure = ex.getMessage();
            alert = isAlertWorthy(ex);
        }
        String message;
        if (!ok && alert && !Boolean.FALSE.equals(connection.getLastPullOk())) {
            notifySyncFailure(connection.getCompanyId(), "Rezervasyonlar HotelRunner'dan alınamadı.");
        }
        if (!ok) {
            message = "Rezervasyonlar alınamadı: " + failure
                    + (counters.received > 0 ? " (bu turda " + counters.describe() + ")" : "");
        } else {
            message = counters.received == 0 ? "Yeni rezervasyon yok." : "Rezervasyonlar: " + counters.describe();
            if (counters.ackFailure != null) {
                ok = false;
                message += " Teslim onayı verilemedi: " + counters.ackFailure;
            }
        }
        recordPull(connection.getId(), ok, message);
        return counters.summary(ok, message);
    }

    private int processAll(ChannelConnection connection, Credentials credentials, List<JsonNode> items, Counters counters) {
        int acknowledged = 0;
        for (JsonNode raw : items) {
            counters.received++;
            ImportResult result;
            try {
                result = importer.handle(connection.getCompanyId(), raw, false);
            } catch (RuntimeException ex) {
                counters.errors++;
                log.warn("HotelRunner rezervasyonu okunamadı (işletme {}): {}", connection.getCompanyId(), ex.getMessage());
                continue;
            }
            counters.count(result);
            // Onay (event=confirm) teslim onayından bağımsızdır: teslim onayı verilemese de rezervasyon onaylanır
            if (result.confirmable() && connection.isAutoConfirm()) {
                confirmOnHotelRunner(credentials, result.record());
            }
            if (!result.ack()) {
                continue;
            }
            try {
                if (acknowledge(credentials, result)) {
                    acknowledged++;
                }
            } catch (HotelRunnerException ex) {
                counters.ackFailure = ex.getMessage();
                if (ex instanceof HotelRunnerException.RateLimited) {
                    break;
                }
            }
        }
        return acknowledged;
    }

    /** Teslim onayı (message_uid). PMS numarası olarak TYS rezervasyon numarası gönderilir. */
    private boolean acknowledge(Credentials credentials, ImportResult result) {
        ChannelReservation record = result.record();
        if (!result.ack() || record.getMessageUid() == null || record.getMessageUid().isBlank()) {
            return false;
        }
        client.confirmDelivery(credentials, record.getMessageUid(),
                record.getReservationId() == null ? null : String.valueOf(record.getReservationId()));
        tx.executeWithoutResult(status -> channelReservations.findById(record.getId()).ifPresent(stored -> {
            stored.setDelivered(true);
            stored.setDeliveredAt(LocalDateTime.now());
            channelReservations.save(stored);
        }));
        record.setDelivered(true);
        return true;
    }

    private void confirmOnHotelRunner(Credentials credentials, ChannelReservation record) {
        String note;
        try {
            client.confirmReservation(credentials, record.getHrNumber());
            note = " HotelRunner'da onaylandı.";
        } catch (HotelRunnerException ex) {
            note = " HotelRunner onayı gönderilemedi: " + ex.getMessage();
        }
        String suffix = note;
        tx.executeWithoutResult(status -> channelReservations.findById(record.getId()).ifPresent(stored -> {
            String base = stored.getMessage() == null ? "" : stored.getMessage();
            stored.setMessage(ChannelReservationMapper.clean(base + suffix, 1000));
            channelReservations.save(stored);
        }));
    }

    private void recordPull(Long connectionId, boolean ok, String message) {
        tx.executeWithoutResult(status -> connections.findById(connectionId).ifPresent(stored -> {
            stored.setLastPullAt(LocalDateTime.now());
            stored.setLastPullOk(ok);
            stored.setLastPullMessage(ChannelReservationMapper.clean(message, 1000));
            connections.save(stored);
        }));
    }

    // ------------------------------------------------------------------ müsaitlik gönderme

    private void drainPendingPush(Long companyId) {
        while (pendingPush.remove(companyId)) {
            ChannelConnection connection = connections.findByCompanyId(companyId).orElse(null);
            if (connection == null || !connection.isEnabled() || !connection.isPushAvailability()) {
                return;
            }
            try {
                pushLocked(connection);
            } catch (RuntimeException ex) {
                log.warn("HotelRunner müsaitlik gönderimi başarısız (işletme {}): {}", companyId, ex.getMessage());
                return;
            }
        }
    }

    PushSummary pushLocked(ChannelConnection connection) {
        Long companyId = connection.getCompanyId();
        LocalDate today = LocalDate.now();
        int days = Math.max(30, Math.min(730, connection.getAvailabilityDays()));
        Map<String, Set<Long>> roomsByInv = pushableRooms(connection);
        Map<String, Map<LocalDate, Integer>> previous = new HashMap<>();
        Map<String, ChannelInventoryState> stateByKey = new HashMap<>();
        Set<String> known = new HashSet<>();
        HotelRunnerRoomTypes.parse(objectMapper, connection.getRoomTypesJson()).forEach(type -> known.add(type.invCode()));
        for (ChannelInventoryState state : inventoryStates.findAllByCompanyId(companyId)) {
            stateByKey.put(key(state.getInvCode(), state.getStayDate()), state);
            if (!known.isEmpty() && !known.contains(state.getInvCode())) {
                continue; // HotelRunner'da artık olmayan oda tipine 0 gönderilmez
            }
            previous.computeIfAbsent(state.getInvCode(), key -> new HashMap<>()).put(state.getStayDate(), state.getAvailability());
        }
        if (roomsByInv.isEmpty() && previous.isEmpty()) {
            return recordPush(connection, new PushSummary(false, 0, 0,
                    "Müsaitlik gönderilmedi: oda eşlemesi yok. Oda eşleme bölümünden HotelRunner oda tiplerini TYS odalarına bağlayın."));
        }
        List<AvailabilityCalculator.Stay> stays = stays(companyId, today, days);
        Map<String, Map<LocalDate, Integer>> computed = AvailabilityCalculator.compute(roomsByInv, stays, today, days);
        List<AvailabilityCalculator.Change> changes = AvailabilityCalculator.diff(computed, previous, today, days);
        if (changes.isEmpty()) {
            return recordPush(connection,
                    new PushSummary(true, 0, 0, "Müsaitlik güncel."));
        }
        int sent = 0;
        try {
            Credentials credentials = credentials(connection);
            for (List<AvailabilityCalculator.Change> chunk : AvailabilityCalculator.chunk(changes, AvailabilityCalculator.MAX_DATES_PER_REQUEST)) {
                UpdateResult result = client.updateDaily(credentials, AvailabilityCalculator.toRequest(chunk));
                if (!result.ok()) {
                    String detail = result.errors() != null && !result.errors().isNull() && result.errors().size() > 0
                            ? " Hata: " + ChannelReservationMapper.clean(result.errors().toString(), 300) : "";
                    return recordPush(connection, new PushSummary(false, changes.size(), sent,
                            "Müsaitlik kısmen gönderildi (" + sent + "/" + changes.size() + " gün kaydı); HotelRunner \""
                                    + result.status() + "\" döndü, kalanlar sonraki eşitlemede gönderilecek." + detail), true);
                }
                saveStates(companyId, chunk, stateByKey);
                sent += chunk.size();
            }
        } catch (HotelRunnerException ex) {
            return recordPush(connection, new PushSummary(false, changes.size(), sent,
                    "Müsaitlik gönderilemedi" + (sent > 0 ? " (" + sent + "/" + changes.size() + " gün kaydı gönderildi)" : "")
                            + ": " + ex.getMessage()), isAlertWorthy(ex));
        }
        Set<String> types = new TreeSet<>();
        changes.forEach(change -> types.add(change.invCode()));
        return recordPush(connection, new PushSummary(true, changes.size(), sent,
                "Müsaitlik gönderildi: " + types.size() + " oda tipi, " + sent + " gün kaydı."));
    }

    /**
     * Müsaitliği gönderilecek oda tipleri → var olan TYS odaları. HotelRunner'da müsaitliği güncellenemeyen
     * (availability_update=false) ve eşleşmeyen rezervasyon tipi (master) gönderilmez.
     */
    private Map<String, Set<Long>> pushableRooms(ChannelConnection connection) {
        Long companyId = connection.getCompanyId();
        Set<Long> existingRooms = new HashSet<>();
        for (Room room : rooms.findAllByCompanyIdOrdered(companyId)) {
            existingRooms.add(room.getId());
        }
        List<RoomType> types = HotelRunnerRoomTypes.parse(objectMapper, connection.getRoomTypesJson());
        Set<String> blocked = new HashSet<>();
        Set<String> known = new HashSet<>();
        for (RoomType type : types) {
            known.add(type.invCode());
            if (!type.availabilityUpdate() || type.master()) {
                blocked.add(type.invCode());
            }
        }
        Map<String, Set<Long>> result = new LinkedHashMap<>();
        for (ChannelRoomMapping mapping : mappings.findAllByCompanyIdOrderByInvCodeAscIdAsc(companyId)) {
            // HotelRunner'da artık olmayan oda tipine gönderilmez (oda tipleri okunduysa)
            boolean removedFromHotelRunner = !known.isEmpty() && !known.contains(mapping.getInvCode());
            if (blocked.contains(mapping.getInvCode()) || removedFromHotelRunner || !existingRooms.contains(mapping.getRoomId())) {
                continue;
            }
            result.computeIfAbsent(mapping.getInvCode(), key -> new HashSet<>()).add(mapping.getRoomId());
        }
        return result;
    }

    private List<AvailabilityCalculator.Stay> stays(Long companyId, LocalDate from, int days) {
        return tx.execute(status -> {
            List<AvailabilityCalculator.Stay> result = new ArrayList<>();
            List<Reservation> candidates = reservations.findOccupancyCandidates(
                    companyId, from.atStartOfDay(), from.plusDays(days).atStartOfDay());
            for (Reservation reservation : candidates) {
                LocalDate in = ReservationDateUtils.toLocalDate(reservation.getCheckInDate());
                LocalDate out = ReservationDateUtils.toLocalDate(reservation.getCheckOutDate());
                if (reservation.getRooms() == null) {
                    continue;
                }
                for (Room room : reservation.getRooms()) {
                    if (room != null) {
                        result.add(new AvailabilityCalculator.Stay(room.getId(), in, out));
                    }
                }
            }
            return result;
        });
    }

    private void saveStates(Long companyId, List<AvailabilityCalculator.Change> chunk, Map<String, ChannelInventoryState> stateByKey) {
        LocalDateTime now = LocalDateTime.now();
        tx.executeWithoutResult(status -> {
            List<ChannelInventoryState> toSave = new ArrayList<>();
            for (AvailabilityCalculator.Change change : chunk) {
                String key = key(change.invCode(), change.date());
                ChannelInventoryState state = stateByKey.get(key);
                if (state == null) {
                    state = new ChannelInventoryState();
                    state.setCompanyId(companyId);
                    state.setInvCode(change.invCode());
                    state.setStayDate(change.date());
                }
                state.setAvailability(change.availability());
                state.setPushedAt(now);
                toSave.add(state);
            }
            List<ChannelInventoryState> saved = inventoryStates.saveAll(toSave);
            saved.forEach(state -> stateByKey.put(key(state.getInvCode(), state.getStayDate()), state));
        });
    }

    /**
     * Bağlantının son gönderim durumu yazılır. Değişiklik yokken her dakika yeniden yazılmaz:
     * son gönderim başarılıysa "güncel" sonucu kaydı değiştirmez, aynı uyarı tekrar yazılmaz.
     */
    private PushSummary recordPush(ChannelConnection connection, PushSummary summary) {
        return recordPush(connection, summary, false);
    }

    /**
     * @param alert hata telefona "senkron hatası" bildirimi olarak gönderilsin mi (yalnız gerçek HotelRunner hatalarında;
     *              oda eşlemesi eksikliği ve kendiliğinden düzelen istek sınırı ertelemesi bildirilmez)
     */
    private PushSummary recordPush(ChannelConnection connection, PushSummary summary, boolean alert) {
        if (summary.changes() == 0 && summary.ok() && Boolean.TRUE.equals(connection.getLastPushOk())) {
            return summary;
        }
        if (summary.changes() == 0 && Boolean.valueOf(summary.ok()).equals(connection.getLastPushOk())
                && summary.message().equals(connection.getLastPushMessage())) {
            return summary;
        }
        if (alert && !summary.ok() && !Boolean.FALSE.equals(connection.getLastPushOk())) {
            notifySyncFailure(connection.getCompanyId(), "Müsaitlik HotelRunner'a gönderilemedi.");
        }
        tx.executeWithoutResult(status -> connections.findById(connection.getId()).ifPresent(stored -> {
            stored.setLastPushAt(LocalDateTime.now());
            stored.setLastPushOk(summary.ok());
            stored.setLastPushMessage(ChannelReservationMapper.clean(summary.message(), 1000));
            connections.save(stored);
        }));
        connection.setLastPushOk(summary.ok());
        connection.setLastPushMessage(summary.message());
        return summary;
    }

    /** HotelRunner istek sınırı dolduğunda istek gönderilmeden ertelenir ve kısa sürede kendiliğinden yapılır: bildirilmez. */
    static boolean isAlertWorthy(HotelRunnerException ex) {
        return !(ex instanceof HotelRunnerException.RateLimited);
    }

    /** Mobil uygulamaya "senkron hatası" bildirimi: yalnız başarılıdan hataya geçişte ve 2 saatte en çok bir kez. */
    private void notifySyncFailure(Long companyId, String what) {
        long now = System.currentTimeMillis();
        Long last = lastFailureNotice.get(companyId);
        if (last != null && now - last < SYNC_FAILURE_NOTICE_MS) {
            return;
        }
        lastFailureNotice.put(companyId, now);
        try {
            events.publishEvent(MobilePushTexts.syncFailure(companyId, what));
        } catch (RuntimeException ex) {
            log.warn("Mobil bildirim hazırlanamadı (işletme {}): {}", companyId, ex.getMessage());
        }
    }

    private static String key(String invCode, LocalDate date) {
        return invCode + "|" + date;
    }

    // ------------------------------------------------------------------ yardımcılar

    private <T> T withLock(Long companyId, Supplier<T> work) {
        ReentrantLock lock = lock(companyId);
        boolean locked;
        try {
            locked = lock.tryLock(45, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Eşitleme kesildi.");
        }
        if (!locked) {
            throw new IllegalStateException("Başka bir eşitleme sürüyor, biraz sonra yeniden deneyin.");
        }
        try {
            return work.get();
        } finally {
            try {
                drainPendingPush(companyId);
            } finally {
                lock.unlock();
            }
        }
    }

    private ReentrantLock lock(Long companyId) {
        return locks.computeIfAbsent(companyId, key -> new ReentrantLock());
    }

    private ChannelConnection requireActive(Long companyId) {
        ChannelConnection connection = connections.findByCompanyId(companyId)
                .orElseThrow(() -> new IllegalArgumentException("HotelRunner bağlantısı tanımlı değil."));
        if (!connection.isEnabled()) {
            throw new IllegalArgumentException("HotelRunner bağlantısı kapalı. Önce bağlantıyı açıp kaydedin.");
        }
        if (!hasCredentials(connection)) {
            throw new IllegalArgumentException("HotelRunner HR ID ve token tanımlı değil.");
        }
        return connection;
    }

    static boolean hasCredentials(ChannelConnection connection) {
        return connection.getHrId() != null && !connection.getHrId().isBlank()
                && connection.getToken() != null && !connection.getToken().isBlank();
    }

    Credentials credentials(ChannelConnection connection) {
        if (!hasCredentials(connection)) {
            throw new HotelRunnerException("HotelRunner HR ID ve token tanımlı değil.", false, null);
        }
        return new Credentials(connection.getCompanyId(), connection.getHrId(), secretCipher.decrypt(connection.getToken()));
    }

    private boolean tokenMatches(ChannelConnection connection, String token) {
        try {
            byte[] expected = secretCipher.decrypt(connection.getToken()).getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(expected, token.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static final class Counters {
        int received;
        int created;
        int updated;
        int cancelled;
        int attention;
        int errors;
        int repeated;
        String ackFailure;

        void count(ImportResult result) {
            if (result.alreadyHandled()) {
                repeated++;
                return;
            }
            ChannelReservationStatus status = result.record().getStatus();
            switch (status) {
                case PROCESSED -> {
                    if (result.created()) {
                        created++;
                    } else {
                        updated++;
                    }
                }
                case CANCELLED -> cancelled++;
                case NEEDS_ATTENTION -> attention++;
                case ERROR -> errors++;
                default -> {
                }
            }
        }

        String describe() {
            List<String> parts = new ArrayList<>();
            if (created > 0) parts.add(created + " yeni");
            if (updated > 0) parts.add(updated + " güncellendi");
            if (cancelled > 0) parts.add(cancelled + " iptal");
            if (attention > 0) parts.add(attention + " ilgilenilmeli");
            if (errors > 0) parts.add(errors + " hata");
            if (repeated > 0) parts.add(repeated + " tekrar (daha önce işlenmiş)");
            return parts.isEmpty() ? "değişiklik yok." : String.join(", ", parts) + ".";
        }

        PullSummary summary(boolean ok, String message) {
            return new PullSummary(ok, received, created, updated, cancelled, attention, errors, 0, message);
        }
    }
}
