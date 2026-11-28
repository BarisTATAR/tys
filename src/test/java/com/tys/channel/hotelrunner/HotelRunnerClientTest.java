package com.tys.channel.hotelrunner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tys.channel.ChannelApiLogService;
import com.tys.channel.hotelrunner.HotelRunnerClient.Credentials;
import com.tys.channel.hotelrunner.HotelRunnerModels.DailyDate;
import com.tys.channel.hotelrunner.HotelRunnerModels.DailyRoom;
import com.tys.channel.hotelrunner.HotelRunnerModels.DailyUpdate;
import com.tys.channel.hotelrunner.HotelRunnerModels.Reservation;
import com.tys.channel.hotelrunner.HotelRunnerModels.ReservationPage;
import com.tys.channel.hotelrunner.HotelRunnerModels.Room;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HotelRunnerClientTest {

    private static final String BASE = "https://hr.test";
    // "+" ve "/" sorgu değerinde kodlanmalı
    private static final Credentials CREDS = new Credentials(7L, "1234", "tok+en/X9");
    private static final String CREDS_QUERY = "token=tok%2Ben%2FX9&hr_id=1234";

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private MockRestServiceServer server;
    private ChannelApiLogService apiLog;
    private HotelRunnerClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = HotelRunnerClient.builder(BASE, 1000, 1000);
        server = MockRestServiceServer.bindTo(builder).build();
        apiLog = mock(ChannelApiLogService.class);
        client = new HotelRunnerClient(builder, objectMapper, new HotelRunnerRateLimiter(100, 100, 100), apiLog);
    }

    @Test
    void roomsRequestCarriesCredentialsButLogDoesNot() {
        server.expect(requestTo(BASE + "/api/v2/apps/rooms?" + CREDS_QUERY))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"rooms":[{"rate_code":"HR:1","inv_code":"HR:1","availability_update":true,"name":"Standard",
                                   "room_capacity":3,"adult_capacity":2,"is_master":false,"channel_codes":["expedia"]}]}
                        """, MediaType.APPLICATION_JSON));

        List<Room> rooms = client.getRooms(CREDS);

        server.verify();
        assertThat(rooms).singleElement().satisfies(room -> {
            assertThat(room.invCode()).isEqualTo("HR:1");
            assertThat(room.availabilityUpdate()).isTrue();
            assertThat(room.channelCodes()).containsExactly("expedia");
        });
        verify(apiLog).record(eq(7L), eq("ROOMS"), eq("GET"), eq("/api/v2/apps/rooms"), eq(200), eq(true), anyLong(),
                argThat(request -> request == null || !request.contains("tok")), any(), isNull());
    }

    @Test
    void undeliveredReservationsAreParsed() throws Exception {
        server.expect(requestTo(BASE + "/api/v2/apps/reservations?" + CREDS_QUERY + "&undelivered=true&per_page=20"))
                .andRespond(withSuccess("""
                        {"reservations":[{"hr_number":"R377873409","state":"reserved","checkin_date":"2026-02-23",
                          "checkout_date":"2026-02-25","rooms":[{"inv_code":"HR:823753","total_adult":2}],
                          "message_uid":"cc90"}],"count":1,"current_page":1,"pages":1}
                        """, MediaType.APPLICATION_JSON));

        ReservationPage page = client.getUndeliveredReservations(CREDS, 20);

        assertThat(page.reservations()).hasSize(1);
        Reservation reservation = objectMapper.treeToValue(page.reservations().get(0), Reservation.class);
        assertThat(reservation.messageUid()).isEqualTo("cc90");
        assertThat(reservation.rooms().get(0).inventoryCode()).isEqualTo("HR:823753");
    }

    @Test
    void unauthorizedIsNotRetryableAndHidesToken() {
        server.expect(requestTo(BASE + "/api/v2/apps/rooms?" + CREDS_QUERY))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("{\"message\":\"invalid token tok+en/X9\"}"));

        assertThatThrownBy(() -> client.getRooms(CREDS))
                .isInstanceOfSatisfying(HotelRunnerException.class, ex -> {
                    assertThat(ex.isRetryable()).isFalse();
                    assertThat(ex.getStatusCode()).isEqualTo(401);
                    assertThat(ex.getMessage()).contains("kimlik bilgileri").doesNotContain("tok+en");
                });
    }

    @Test
    void serverErrorIsRetryable() {
        server.expect(requestTo(BASE + "/api/v2/apps/rooms?" + CREDS_QUERY))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> client.getRooms(CREDS))
                .isInstanceOfSatisfying(HotelRunnerException.class, ex -> assertThat(ex.isRetryable()).isTrue());
    }

    @Test
    void dailyAvailabilityUpdateSendsJsonBody() {
        server.expect(requestTo(BASE + "/api/v2/apps/rooms/daily?" + CREDS_QUERY))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("""
                        {"rooms":[{"inv_code":"HR:1","dates":[{"date":"2026-12-08","availability":"4"}]}]}
                        """, true))
                .andRespond(withSuccess("{\"status\":\"try_again\",\"transaction_id\":\"9\",\"errors\":[]}", MediaType.APPLICATION_JSON));

        HotelRunnerModels.UpdateResult result = client.updateDaily(CREDS,
                new DailyUpdate(List.of(new DailyRoom("HR:1", List.of(new DailyDate("2026-12-08", "4"))))));

        server.verify();
        assertThat(result.ok()).isFalse();
        assertThat(result.transactionId()).isEqualTo("9");
        // HTTP 200 + "try_again": istek kayıtlarında başarılı görünmez
        verify(apiLog).record(eq(7L), eq("AVAILABILITY"), eq("PUT"), eq("/api/v2/apps/rooms/daily"), eq(200), eq(false), anyLong(),
                any(), any(), eq("HotelRunner \"try_again\" döndü."));
    }

    @Test
    void confirmDeliveryAndStateUpdate() {
        server.expect(requestTo(BASE + "/api/v2/apps/reservations/~?" + CREDS_QUERY + "&message_uid=cc90&pms_number=42"))
                .andExpect(method(HttpMethod.PUT))
                .andRespond(withSuccess("{\"status\":\"ok\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/v2/apps/reservations/fire?" + CREDS_QUERY + "&hr_number=R1&event=confirm"))
                .andExpect(method(HttpMethod.PUT))
                .andRespond(withSuccess("{\"status\":\"error\",\"message\":\"state_change_is_not_available\"}", MediaType.APPLICATION_JSON));

        client.confirmDelivery(CREDS, "cc90", "42");
        assertThatThrownBy(() -> client.confirmReservation(CREDS, "R1"))
                .isInstanceOf(HotelRunnerException.class)
                .hasMessageContaining("state_change_is_not_available");
        server.verify();
        verify(apiLog).record(eq(7L), eq("CONFIRM_DELIVERY"), eq("PUT"), eq("/api/v2/apps/reservations/~"), eq(200), eq(true), anyLong(),
                any(), any(), isNull());
        verify(apiLog).record(eq(7L), eq("CONFIRM_RESERVATION"), eq("PUT"), eq("/api/v2/apps/reservations/fire"), eq(200), eq(false), anyLong(),
                any(), any(), eq("HotelRunner \"error\" döndü: state_change_is_not_available"));
    }

    @Test
    void rateLimitStopsBeforeSending() {
        RestClient.Builder builder = HotelRunnerClient.builder(BASE, 1000, 1000);
        MockRestServiceServer limited = MockRestServiceServer.bindTo(builder).build();
        HotelRunnerClient oneRequest = new HotelRunnerClient(builder, objectMapper, new HotelRunnerRateLimiter(1, 100, 100), apiLog);
        limited.expect(requestTo(BASE + "/api/v2/apps/rooms?" + CREDS_QUERY))
                .andRespond(withSuccess("{\"rooms\":[]}", MediaType.APPLICATION_JSON));

        oneRequest.getRooms(CREDS);

        assertThatThrownBy(() -> oneRequest.getRooms(CREDS)).isInstanceOf(HotelRunnerException.RateLimited.class);
        limited.verify();
    }
}
