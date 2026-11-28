package com.tys.channel;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tys.channel.ChannelReservationMapper.GuestCounts;
import com.tys.channel.hotelrunner.HotelRunnerModels.Reservation;
import com.tys.channel.hotelrunner.HotelRunnerModels.ReservationRoom;
import com.tys.enums.PaymentType;
import com.tys.enums.ReservationType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChannelReservationMapperTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private Reservation reservation(String json) throws Exception {
        return objectMapper.readValue(json, Reservation.class);
    }

    @Test
    void parsesDocumentedReservationFields() throws Exception {
        Reservation r = reservation("""
                {"reservation_id":1,"hr_number":"R1","provider_number":"EXP-9","channel":"expedia",
                 "channel_display":"Expedia","state":"reserved","total":"130.0","currency":"USD",
                 "checkin_date":"2026-02-23","checkout_date":"2026-02-25","requires_response":true,
                 "next_states":["confirm"],"guest_national_id":"10000000146","guest_is_citizen":true,
                 "address":{"street":"Cesme Mh.","street_2":"No:1","phone":"+905321234567","city":"Izmir"},
                 "rooms":[{"state":"reserved","inv_code":"HR:1","non_refundable":true,"total_guest":3,"total_adult":2,
                           "child_ages":[1],"meal_plan":"bed-breakfast","name":"Family Room"}],
                 "message_uid":"abc","unknown_field":123}
                """);

        assertThat(r.hrNumber()).isEqualTo("R1");
        assertThat(r.total()).isEqualByComparingTo("130");
        assertThat(r.checkinDate()).hasToString("2026-02-23");
        assertThat(r.address().street2()).isEqualTo("No:1");
        assertThat(r.rooms().get(0).inventoryCode()).isEqualTo("HR:1");
        assertThat(r.rooms().get(0).nonRefundable()).isTrue();
        assertThat(r.nextStates()).containsExactly("confirm");
        assertThat(r.isCanceled()).isFalse();
    }

    @Test
    void namesAreCleanedToTysNameRule() throws Exception {
        assertThat(ChannelReservationMapper.personName("Jean-Luc D'Arcy")).isEqualTo("Jean-Luc D'Arcy");
        assertThat(ChannelReservationMapper.personName(" 123 John <b>Smith</b>")).isEqualTo("John b Smith b");
        assertThat(ChannelReservationMapper.personName("1234")).isNull();

        String[] split = ChannelReservationMapper.guestName(reservation("{\"hr_number\":\"R\",\"guest\":\"Ayşe Nur Yılmaz\"}"));
        assertThat(split).containsExactly("Ayşe Nur", "Yılmaz");
        String[] fallback = ChannelReservationMapper.guestName(reservation("{\"hr_number\":\"R\"}"));
        assertThat(fallback[0]).isEqualTo("Misafir");
    }

    @Test
    void onlyTurkishMobilesAndValidTcknAreStored() throws Exception {
        assertThat(ChannelReservationMapper.mobilePhone("+90 532 123 45 67")).isEqualTo("5321234567");
        assertThat(ChannelReservationMapper.mobilePhone("05321234567")).isEqualTo("5321234567");
        assertThat(ChannelReservationMapper.mobilePhone("+44 20 7946 0958")).isNull();
        assertThat(ChannelReservationMapper.email("guest@example.com")).isEqualTo("guest@example.com");
        assertThat(ChannelReservationMapper.email("not-an-email")).isNull();

        assertThat(ChannelReservationMapper.tckn(reservation(
                "{\"hr_number\":\"R\",\"guest_national_id\":\"10000000146\",\"guest_is_citizen\":true}"))).isEqualTo("10000000146");
        assertThat(ChannelReservationMapper.tckn(reservation(
                "{\"hr_number\":\"R\",\"guest_national_id\":\"10000000146\",\"guest_is_citizen\":false}"))).isNull();
        assertThat(ChannelReservationMapper.tckn(reservation(
                "{\"hr_number\":\"R\",\"guest_national_id\":\"12345678910\"}"))).isNull();
    }

    @Test
    void guestCountsSplitBabiesFromChildren() throws Exception {
        Reservation r = reservation("""
                {"hr_number":"R","rooms":[
                  {"total_guest":3,"total_adult":2,"child_ages":[1]},
                  {"total_guest":4,"total_adult":2,"child_ages":[5,0]},
                  {"state":"canceled","total_guest":2,"total_adult":2}]}
                """);
        List<ReservationRoom> active = ChannelReservationMapper.activeRooms(r);

        GuestCounts counts = ChannelReservationMapper.counts(active, 7);

        assertThat(active).hasSize(2);
        assertThat(counts).isEqualTo(new GuestCounts(4, 1, 2));
        assertThat(ChannelReservationMapper.counts(List.of(), 2).adults()).isEqualTo(2);
    }

    @Test
    void mealPlanAndPaymentMapping() throws Exception {
        assertThat(ChannelReservationMapper.reservationType(ChannelReservationMapper.activeRooms(reservation(
                "{\"hr_number\":\"R\",\"rooms\":[{\"meal_plan\":\"room-only\"}]}")))).isEqualTo(ReservationType.ROOM_ONLY);
        assertThat(ChannelReservationMapper.reservationType(ChannelReservationMapper.activeRooms(reservation(
                "{\"hr_number\":\"R\",\"rooms\":[{\"meal_plan\":\"half-board\"}]}")))).isEqualTo(ReservationType.ROOM_WITH_BREAKFAST);
        assertThat(ChannelReservationMapper.paymentType("cash")).isEqualTo(PaymentType.CASH);
        assertThat(ChannelReservationMapper.paymentType("credit_card")).isEqualTo(PaymentType.CREDIT_CARD);
        assertThat(ChannelReservationMapper.isTry("TRY")).isTrue();
        assertThat(ChannelReservationMapper.isTry("EUR")).isFalse();
    }

    @Test
    void messageCarriesChannelDetailsWithinTextRules() throws Exception {
        Reservation r = reservation("""
                {"hr_number":"R377873409","provider_number":"OTZ-55","channel":"otelz","channel_display":"Otelz",
                 "total":1500,"currency":"EUR","paid_amount":0,"payment":"bank_transfer","note":"<geç giriş> %s",
                 "rooms":[{"name":"Deluxe","meal_plan_presentation":"Bed and breakfast","non_refundable":true}]}
                """.formatted("x".repeat(2000)));

        String message = ChannelReservationMapper.message(r, ChannelReservationMapper.activeRooms(r), "+44 1234", false);

        assertThat(message).startsWith("HotelRunner · Otelz · R377873409 · Kanal no: OTZ-55");
        assertThat(message).contains("Oda: Deluxe (Bed and breakfast) · iade edilmez");
        assertThat(message).contains("Tutar: 1500.00 EUR · Ödeme: havale/EFT");
        assertThat(message).contains("Ödeme kaydı açılmadı");
        assertThat(message).contains("Telefon: +44 1234");
        assertThat(message).doesNotContain("<").doesNotContain(">");
        assertThat(message.length()).isLessThanOrEqualTo(1000);
    }

    @Test
    void roomSummaryGroupsSameRoomTypes() throws Exception {
        Reservation r = reservation("""
                {"hr_number":"R","rooms":[{"name":"Standard"},{"name":"Standard"},{"name":"Suite"}]}
                """);

        assertThat(ChannelReservationMapper.roomSummary(ChannelReservationMapper.activeRooms(r)))
                .isEqualTo("Standard ×2, Suite");
    }
}
