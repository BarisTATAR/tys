package com.tys.channel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tys.channel.ChannelDtos.RoomType;
import com.tys.channel.ChannelReservationMapper.GuestCounts;
import com.tys.channel.hotelrunner.HotelRunnerModels.Reservation;
import com.tys.channel.hotelrunner.HotelRunnerModels.ReservationRoom;
import com.tys.client.SnfEnumUlkeler;
import com.tys.dto.RoomDto;
import com.tys.enums.ChannelReservationStatus;
import com.tys.enums.ReservationStatus;
import com.tys.enums.ReservationType;
import com.tys.mobile.MobilePushTexts;
import com.tys.mobile.MobilePushTexts.ChannelOutcome;
import com.tys.model.ChannelConnection;
import com.tys.model.ChannelReservation;
import com.tys.model.ChannelRoomMapping;
import com.tys.model.Room;
import com.tys.repository.ChannelConnectionRepository;
import com.tys.repository.ChannelReservationRepository;
import com.tys.repository.ChannelRoomMappingRepository;
import com.tys.repository.ReservationRepository;
import com.tys.request.CreateGuestRequest;
import com.tys.request.CreatePaymentRequest;
import com.tys.request.CreateReservationRequest;
import com.tys.request.CreateRoomRequest;
import com.tys.service.ReservationService;
import com.tys.service.RoomService;
import com.tys.util.ReservationDateUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * HotelRunner rezervasyonunu TYS'ye işler.
 * <ul>
 *   <li>Yeni: eşlenen oda tipinden, tarihlerde boş TYS odası seçilir ve "Rezervasyon Yapıldı" durumunda rezervasyon açılır.</li>
 *   <li>Değişiklik: check-in yapılmamışsa tarih, oda ve kişi sayıları güncellenir (mevcut odalar boşsa korunur).</li>
 *   <li>İptal: check-in yapılmamışsa TYS rezervasyonu iptal edilir, oda boşalır.</li>
 *   <li>Eşleme yok, müsait oda yok, check-in yapılmış gibi durumlar "İlgilenilmeli" olarak kaydedilir; TYS'de tahmini kayıt açılmaz.</li>
 * </ul>
 * Aynı HotelRunner rezervasyonu (hr_number) ikinci kez TYS rezervasyonu açmaz; aynı mesaj (message_uid) yeniden işlenmez.
 * Eşzamanlı işleme {@link ChannelSyncService} içinde işletme kilidiyle sıraya alınır.
 */
@Slf4j
@Service
public class ChannelReservationImporter {

    public record ImportResult(ChannelReservation record, boolean ack, boolean created, boolean alreadyHandled,
                               boolean confirmable) {
    }

    /** Otomatik işlenemeyen, işletmenin ilgilenmesi gereken durum (işlem geri alınır, kayıt "İlgilenilmeli" olur). */
    static final class NeedsAttention extends RuntimeException {
        NeedsAttention(String message) {
            super(message);
        }
    }

    private record Decision(ChannelReservationStatus status, String message, Long reservationId, boolean created) {
    }

    /** Kanaldan gelen değişiklik mevcut TYS rezervasyonuna uygulandı (mobil bildirim bu öneke bakar). */
    private static final String UPDATED_PREFIX = "Rezervasyon güncellendi: #";

    private final ChannelReservationRepository channelReservations;
    private final ChannelRoomMappingRepository mappings;
    private final ChannelConnectionRepository connections;
    private final ReservationRepository reservations;
    private final RoomService roomService;
    private final ReservationService reservationService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;

    public ChannelReservationImporter(ChannelReservationRepository channelReservations,
                                      ChannelRoomMappingRepository mappings,
                                      ChannelConnectionRepository connections,
                                      ReservationRepository reservations,
                                      RoomService roomService,
                                      ReservationService reservationService,
                                      ObjectMapper objectMapper,
                                      PlatformTransactionManager transactionManager,
                                      ApplicationEventPublisher events) {
        this.channelReservations = channelReservations;
        this.mappings = mappings;
        this.connections = connections;
        this.reservations = reservations;
        this.roomService = roomService;
        this.reservationService = reservationService;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
        this.events = events;
    }

    /**
     * @param force true: aynı mesaj daha önce işlenmiş olsa da yeniden işle ("Yeniden işle" düğmesi)
     * @throws IllegalArgumentException rezervasyon verisi okunamadı (teslim onayı verilmez)
     */
    public ImportResult handle(Long companyId, JsonNode raw, boolean force) {
        Reservation reservation;
        try {
            reservation = objectMapper.treeToValue(raw, Reservation.class);
        } catch (Exception ex) {
            throw new IllegalArgumentException("HotelRunner rezervasyon verisi okunamadı: " + ex.getMessage());
        }
        if (reservation == null || reservation.hrNumber() == null || reservation.hrNumber().isBlank()) {
            throw new IllegalArgumentException("HotelRunner rezervasyon kodu (hr_number) yok.");
        }
        String hrNumber = ChannelReservationMapper.clean(reservation.hrNumber(), 60);
        ChannelReservation existing = tx.execute(status ->
                channelReservations.findByCompanyIdAndHrNumber(companyId, hrNumber).orElse(null));
        if (existing != null && !force && reservation.messageUid() != null
                && reservation.messageUid().equals(existing.getMessageUid())
                && existing.getStatus() != ChannelReservationStatus.ERROR) {
            // Aynı teslim mesajı tekrar geldi (teslim onayı ulaşmamış olabilir): yeniden işlenmez, onay yeniden verilir
            return new ImportResult(existing, true, false, true, false);
        }
        ChannelReservationStatus previousStatus = existing == null ? null : existing.getStatus();
        LocalDateTime now = LocalDateTime.now();
        ChannelReservation record = existing != null ? existing : newRecord(companyId, hrNumber, now);
        Long originalId = record.getId();
        String previousPayload = record.getPayload();
        fill(record, reservation, raw, now);

        Decision decision;
        ChannelReservation saved;
        Decision[] applied = new Decision[1];
        try {
            // TYS rezervasyonu ve kanal kaydı aynı işlemde yazılır: biri yazılamazsa ikisi de geri alınır
            saved = tx.execute(status -> {
                applied[0] = apply(companyId, record, reservation, previousPayload);
                applyDecision(record, applied[0]);
                return channelReservations.save(record);
            });
            decision = applied[0];
        } catch (NeedsAttention | IllegalArgumentException | IllegalStateException | ResponseStatusException
                 | DataIntegrityViolationException ex) {
            decision = new Decision(ChannelReservationStatus.NEEDS_ATTENTION, reason(ex), existingReservationId(existing), false);
            saved = saveOutcome(record, originalId, decision);
        } catch (RuntimeException ex) {
            log.warn("HotelRunner rezervasyonu {} işlenemedi", hrNumber, ex);
            decision = new Decision(ChannelReservationStatus.ERROR,
                    "Geçici hata, HotelRunner yeniden gönderdiğinde tekrar denenecek: " + reason(ex),
                    existingReservationId(existing), false);
            saved = saveOutcome(record, originalId, decision);
        }
        boolean ack = decision.status() != ChannelReservationStatus.ERROR;
        boolean confirmable = decision.created() && Boolean.TRUE.equals(reservation.requiresResponse())
                && reservation.nextStates() != null && reservation.nextStates().contains("confirm");
        if (!force) {
            // "Yeniden işle" kullanıcının kendi işlemi: bildirim yalnız kanaldan gelen rezervasyonlarda gider
            notifyMobile(companyId, previousStatus, decision, reservation, hrNumber);
        }
        return new ImportResult(saved, ack, decision.created(), false, confirmable);
    }

    private void notifyMobile(Long companyId, ChannelReservationStatus previousStatus, Decision decision,
                              Reservation reservation, String hrNumber) {
        try {
            boolean updated = decision.message() != null && decision.message().startsWith(UPDATED_PREFIX);
            String channel = reservation.channelDisplay() != null && !reservation.channelDisplay().isBlank()
                    ? reservation.channelDisplay() : reservation.channel();
            var event = MobilePushTexts.forChannelReservation(companyId, new ChannelOutcome(previousStatus, decision.status(),
                    decision.created(), updated, decision.reservationId(), hrNumber, channel,
                    reservation.checkinDate(), reservation.checkoutDate(), reservation.totalRooms()));
            if (event != null) {
                events.publishEvent(event);
            }
        } catch (RuntimeException ex) {
            log.warn("Mobil bildirim hazırlanamadı ({}): {}", hrNumber, ex.getMessage());
        }
    }

    private static Long existingReservationId(ChannelReservation existing) {
        return existing == null ? null : existing.getReservationId();
    }

    private ChannelReservation saveOutcome(ChannelReservation record, Long originalId, Decision decision) {
        // Geri alınan işlemde verilen kimlik geçersizdir
        record.setId(originalId);
        applyDecision(record, decision);
        return tx.execute(status -> channelReservations.save(record));
    }

    private void applyDecision(ChannelReservation record, Decision decision) {
        record.setStatus(decision.status());
        record.setMessage(ChannelReservationMapper.clean(decision.message(), 1000));
        record.setReservationId(decision.reservationId());
    }

    private ChannelReservation newRecord(Long companyId, String hrNumber, LocalDateTime now) {
        ChannelReservation record = new ChannelReservation();
        record.setCompanyId(companyId);
        record.setHrNumber(hrNumber);
        record.setReceivedAt(now);
        record.setStatus(ChannelReservationStatus.ERROR);
        return record;
    }

    private void fill(ChannelReservation record, Reservation reservation, JsonNode raw, LocalDateTime now) {
        String[] name = ChannelReservationMapper.guestName(reservation);
        List<ReservationRoom> active = ChannelReservationMapper.activeRooms(reservation);
        record.setProviderNumber(ChannelReservationMapper.clean(reservation.providerNumber(), 100));
        record.setChannelCode(ChannelReservationMapper.clean(reservation.channel(), 60));
        String channel = reservation.channelDisplay() != null && !reservation.channelDisplay().isBlank()
                ? reservation.channelDisplay() : reservation.channel();
        record.setChannelDisplay(ChannelReservationMapper.clean(channel, 120));
        record.setHrState(ChannelReservationMapper.clean(reservation.state(), 30));
        record.setGuestName(ChannelReservationMapper.clean(name[1] == null ? name[0] : name[0] + " " + name[1], 200));
        record.setCheckIn(reservation.checkinDate());
        record.setCheckOut(reservation.checkoutDate());
        record.setRoomSummary(ChannelReservationMapper.roomSummary(active.isEmpty() && reservation.rooms() != null
                ? reservation.rooms().stream().filter(Objects::nonNull).toList() : active));
        record.setTotal(ChannelReservationMapper.money(reservation.total()));
        record.setCurrency(ChannelReservationMapper.clean(reservation.currency(), 10));
        if (!Objects.equals(record.getMessageUid(), reservation.messageUid())) {
            record.setDelivered(false);
            record.setDeliveredAt(null);
        }
        record.setMessageUid(ChannelReservationMapper.clean(reservation.messageUid(), 100));
        record.setHrUpdatedAt(ChannelReservationMapper.clean(reservation.updatedAt(), 40));
        record.setPayload(raw.toString());
        record.setUpdatedAt(now);
    }

    private Decision apply(Long companyId, ChannelReservation record, Reservation reservation, String previousPayload) {
        List<ReservationRoom> lines = ChannelReservationMapper.activeRooms(reservation);
        Long existingId = record.getReservationId();
        com.tys.model.Reservation existing = existingId == null ? null : reservations.findById(existingId).orElse(null);
        if (existing != null && existing.getCompany() != null && !companyId.equals(existing.getCompany().getId())) {
            existing = null;
        }

        if (reservation.isCanceled() || lines.isEmpty()) {
            String reason = reservation.cancelReason() != null && !reservation.cancelReason().isBlank()
                    ? " Sebep: " + reservation.cancelReason().trim() + "." : "";
            if (existing != null && existing.getReservationStatus() != ReservationStatus.CANCELLED) {
                reservationService.cancelChannelReservation(existing.getId(), companyId);
                return new Decision(ChannelReservationStatus.CANCELLED,
                        "Kanal iptal etti; TYS rezervasyonu #" + existing.getId() + " iptal edildi, oda boşaldı." + reason,
                        existing.getId(), false);
            }
            return new Decision(ChannelReservationStatus.CANCELLED, "Kanal iptal etti." + reason,
                    existing == null ? null : existing.getId(), false);
        }

        LocalDate checkIn = reservation.checkinDate();
        LocalDate checkOut = reservation.checkoutDate();
        if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
            throw new NeedsAttention("Kanaldan gelen giriş/çıkış tarihleri geçersiz (" + checkIn + " – " + checkOut + ").");
        }
        if (existing != null && existing.getReservationStatus() == ReservationStatus.CANCELLED) {
            throw new NeedsAttention("TYS'de iptal edilmiş rezervasyon #" + existing.getId()
                    + " için kanaldan güncelleme geldi (kanalda hâlâ geçerli). Elle kontrol edin.");
        }
        if (existingId != null && existing == null) {
            // TYS'de silinmiş (bu sürümden önce silinen kanal rezervasyonları): kendiliğinden yeniden açılmaz
            throw new NeedsAttention("TYS'de silinmiş rezervasyon #" + existingId
                    + " için kanaldan güncelleme geldi (kanalda hâlâ geçerli). Elle kontrol edin.");
        }
        if (existing != null && (existing.getReservationStatus() == ReservationStatus.CHECK_IN_DONE
                || existing.getReservationStatus() == ReservationStatus.CHECK_OUT_DONE)) {
            boolean sameDates = checkIn.equals(ReservationDateUtils.toLocalDate(existing.getCheckInDate()))
                    && checkOut.equals(ReservationDateUtils.toLocalDate(existing.getCheckOutDate()));
            int roomCount = existing.getRooms() == null ? 0 : existing.getRooms().size();
            if (sameDates && roomCount == lines.size()) {
                return new Decision(ChannelReservationStatus.PROCESSED,
                        "Kanal güncellemesi alındı; tarih ve oda sayısı aynı (rezervasyon #" + existing.getId() + ").",
                        existing.getId(), false);
            }
            throw new NeedsAttention("Misafir check-in yapmış; kanaldan gelen değişiklik (" + checkIn + " – " + checkOut
                    + ", " + lines.size() + " oda) otomatik uygulanmadı. Rezervasyon #" + existing.getId() + "'i elle güncelleyin.");
        }

        List<RoomDto> chosen = chooseRooms(companyId, lines, checkIn, checkOut, existing);
        List<Integer> roomNumbers = chosen.stream().map(RoomDto::getNumber).toList();
        String roomsText = roomNumbers.stream().map(String::valueOf).collect(Collectors.joining(", "));
        GuestCounts counts = ChannelReservationMapper.counts(lines, reservation.totalGuests());
        ReservationType type = ChannelReservationMapper.reservationType(lines);
        String rawPhone = reservation.address() == null ? null : reservation.address().phone();
        String mobile = ChannelReservationMapper.mobilePhone(rawPhone);
        boolean recordPayment = ChannelReservationMapper.isTry(reservation.currency()) && reservation.total() != null;

        if (existing == null) {
            String message = ChannelReservationMapper.message(reservation, lines, mobile == null ? rawPhone : null,
                    recordPayment || reservation.total() == null);
            Long id = reservationService.createReservation(
                    createRequest(reservation, checkIn, checkOut, roomNumbers, counts, type, message, mobile, recordPayment),
                    companyId);
            return new Decision(ChannelReservationStatus.PROCESSED,
                    "Rezervasyon oluşturuldu: #" + id + ", oda " + roomsText + ".", id, true);
        }

        // Açıklama işletme tarafından değiştirilmediyse kanal bilgisiyle yenilenir
        String newMessage = ChannelReservationMapper.message(reservation, lines, mobile == null ? rawPhone : null, true);
        Set<String> generated = previousMessages(previousPayload);
        String current = existing.getReservationMessage() == null ? "" : existing.getReservationMessage().trim();
        boolean messageEditedByHotel = !current.isEmpty() && !generated.isEmpty() && !generated.contains(current);
        reservationService.applyChannelChange(existing.getId(), companyId, checkIn, checkOut, roomNumbers,
                counts.adults(), counts.children(), counts.babies(), type, messageEditedByHotel ? null : newMessage);
        return new Decision(ChannelReservationStatus.PROCESSED,
                UPDATED_PREFIX + existing.getId() + ", oda " + roomsText + ", " + checkIn + " – " + checkOut + "."
                        + (messageEditedByHotel ? " Açıklama elle değiştirildiği için yenilenmedi." : ""),
                existing.getId(), false);
    }

    /** Önceki teslim mesajından üretilmiş olabilecek açıklamalar (işletme açıklamayı değiştirmiş mi diye bakılır). */
    private Set<String> previousMessages(String previousPayload) {
        Reservation previous = parse(previousPayload);
        if (previous == null) {
            return Set.of();
        }
        List<ReservationRoom> lines = ChannelReservationMapper.activeRooms(previous);
        String rawPhone = previous.address() == null ? null : previous.address().phone();
        String unsavedPhone = ChannelReservationMapper.mobilePhone(rawPhone) == null ? rawPhone : null;
        Set<String> messages = new HashSet<>();
        messages.add(ChannelReservationMapper.message(previous, lines, unsavedPhone, true).trim());
        messages.add(ChannelReservationMapper.message(previous, lines, unsavedPhone, false).trim());
        return messages;
    }

    private Reservation parse(String payload) {
        if (payload == null || payload.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(payload, Reservation.class);
        } catch (Exception ex) {
            return null;
        }
    }

    private CreateReservationRequest createRequest(Reservation reservation, LocalDate checkIn, LocalDate checkOut,
                                                   List<Integer> roomNumbers, GuestCounts counts, ReservationType type,
                                                   String message, String mobile, boolean recordPayment) {
        String[] name = ChannelReservationMapper.guestName(reservation);
        var address = reservation.address();
        String country = address != null && address.countryCode() != null ? address.countryCode() : reservation.country();
        CreateGuestRequest guest = CreateGuestRequest.builder()
                .name(name[0])
                .surname(name[1])
                .phoneNumber(mobile)
                .email(address == null ? null : ChannelReservationMapper.email(address.email()))
                .identityNumber(ChannelReservationMapper.tckn(reservation))
                .city(address == null ? null : ChannelReservationMapper.clean(address.city(), 100))
                .address(ChannelReservationMapper.address(address))
                .countryCode("TR".equalsIgnoreCase(country) ? SnfEnumUlkeler.TURKIYE : null)
                .isContact(true)
                .build();
        List<CreateRoomRequest> rooms = new ArrayList<>();
        for (Integer number : roomNumbers) {
            CreateRoomRequest room = new CreateRoomRequest();
            room.setNumber(number);
            rooms.add(room);
        }
        List<CreatePaymentRequest> payments = new ArrayList<>();
        if (recordPayment) {
            BigDecimal total = ChannelReservationMapper.money(reservation.total());
            BigDecimal paid = reservation.paidAmount() == null ? BigDecimal.ZERO : ChannelReservationMapper.money(reservation.paidAmount());
            if (paid.compareTo(total) > 0) {
                paid = total;
            }
            payments.add(CreatePaymentRequest.builder()
                    .amount(total)
                    .advancePayment(paid.signum() > 0 ? paid : null)
                    .advancePaymentType(paid.signum() > 0 ? ChannelReservationMapper.paymentType(reservation.payment()) : null)
                    .paymentDate(LocalDate.now())
                    .build());
        }
        return CreateReservationRequest.builder()
                .adultGuestNumber(counts.adults())
                .childGuestNumber(counts.children())
                .babyGuestNumber(counts.babies())
                .checkInDate(checkIn.atStartOfDay())
                .checkOutDate(checkOut.atStartOfDay())
                .guestList(List.of(guest))
                .reservationMessage(message)
                .roomList(rooms)
                .paymentList(payments.isEmpty() ? null : payments)
                .reservationType(type)
                .reservationStatus(ReservationStatus.RESERVATION_MADE)
                .build();
    }

    /**
     * Her oda satırına eşlenen tipten boş bir TYS odası: önce rezervasyonun mevcut odaları, sonra kişi sayısına
     * yeten en küçük kapasite, sonra oda numarası. Oda kilidi ve son müsaitlik denetimi rezervasyon kaydında yapılır.
     */
    private List<RoomDto> chooseRooms(Long companyId, List<ReservationRoom> lines, LocalDate checkIn, LocalDate checkOut,
                                      com.tys.model.Reservation existing) {
        Map<String, List<Long>> roomsByInv = new LinkedHashMap<>();
        for (ChannelRoomMapping mapping : mappings.findAllByCompanyIdOrderByInvCodeAscIdAsc(companyId)) {
            roomsByInv.computeIfAbsent(mapping.getInvCode(), key -> new ArrayList<>()).add(mapping.getRoomId());
        }
        Set<String> masterCodes = masterInvCodes(companyId);
        List<RoomDto> available = roomService.getAvailableRoomsExcludingReservation(
                checkIn.atStartOfDay(), checkOut.atStartOfDay(), companyId, existing == null ? null : existing.getId());
        Map<Long, RoomDto> availableById = new LinkedHashMap<>();
        available.forEach(room -> availableById.put(room.getId(), room));
        Set<Long> currentRoomIds = new HashSet<>();
        if (existing != null && existing.getRooms() != null) {
            existing.getRooms().stream().filter(Objects::nonNull).map(Room::getId).forEach(currentRoomIds::add);
        }
        List<ReservationRoom> ordered = new ArrayList<>(lines);
        ordered.sort(Comparator.comparingInt(ChannelReservationImporter::guestsOf).reversed());
        Set<Long> used = new HashSet<>();
        List<RoomDto> chosen = new ArrayList<>();
        for (ReservationRoom line : ordered) {
            String inv = line.inventoryCode();
            String label = (line.name() != null && !line.name().isBlank() ? line.name().trim() : "Oda") + " (" + inv + ")";
            if (inv != null && masterCodes.contains(inv)) {
                throw new NeedsAttention("Rezervasyon HotelRunner'ın eşleşmeyen oda tipiyle geldi: " + label
                        + ". HotelRunner kanal eşlemesini düzeltin ve rezervasyonu TYS'de elle açın.");
            }
            List<Long> mapped = inv == null ? null : roomsByInv.get(inv);
            if (mapped == null || mapped.isEmpty()) {
                throw new NeedsAttention("Oda tipi eşlenmemiş: " + label
                        + ". Kanal Yönetimi → Oda eşleme bölümünden TYS odalarını bağlayıp \"Yeniden işle\"ye basın.");
            }
            int guests = guestsOf(line);
            List<RoomDto> candidates = mapped.stream()
                    .filter(availableById::containsKey)
                    .filter(id -> !used.contains(id))
                    .map(availableById::get)
                    .sorted(Comparator
                            .comparing((RoomDto room) -> currentRoomIds.contains(room.getId()) ? 0 : 1)
                            .thenComparing(room -> room.getCapacity() == null || room.getCapacity() >= guests ? 0 : 1)
                            .thenComparing(room -> room.getCapacity() == null ? Integer.MAX_VALUE : room.getCapacity())
                            .thenComparing(room -> room.getNumber() == null ? Integer.MAX_VALUE : room.getNumber()))
                    .toList();
            if (candidates.isEmpty()) {
                throw new NeedsAttention("Müsait oda yok: " + label + ", " + checkIn + " – " + checkOut + ". Bu tipe bağlı "
                        + mapped.size() + " odanın hepsi dolu (fazla satış). Oda atamasını elle yapın veya misafirle iletişime geçin.");
            }
            RoomDto pick = candidates.get(0);
            used.add(pick.getId());
            chosen.add(pick);
        }
        chosen.sort(Comparator.comparing(room -> room.getNumber() == null ? Integer.MAX_VALUE : room.getNumber()));
        return chosen;
    }

    private Set<String> masterInvCodes(Long companyId) {
        ChannelConnection connection = connections.findByCompanyId(companyId).orElse(null);
        if (connection == null) {
            return Set.of();
        }
        Set<String> codes = new HashSet<>();
        for (RoomType type : HotelRunnerRoomTypes.parse(objectMapper, connection.getRoomTypesJson())) {
            if (type.master()) {
                codes.add(type.invCode());
            }
        }
        return codes;
    }

    private static int guestsOf(ReservationRoom line) {
        int adults = line.totalAdult() == null ? 0 : line.totalAdult();
        int total = line.totalGuest() == null ? adults : line.totalGuest();
        int babies = 0;
        if (line.childAges() != null) {
            for (Integer age : line.childAges()) {
                if (age != null && age >= 0 && age < ChannelReservationMapper.BABY_MAX_AGE_EXCLUSIVE) {
                    babies++;
                }
            }
        }
        return Math.max(adults, total - babies);
    }

    private static String reason(Throwable ex) {
        String message = ex instanceof ResponseStatusException rse ? rse.getReason() : ex.getMessage();
        if (ex instanceof DataIntegrityViolationException) {
            message = "Kayıt çakışması (aynı oda veya rezervasyon eşzamanlı güncellendi).";
        }
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }
}
