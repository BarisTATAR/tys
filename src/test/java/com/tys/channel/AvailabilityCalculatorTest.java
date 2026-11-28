package com.tys.channel;

import com.tys.channel.AvailabilityCalculator.Change;
import com.tys.channel.AvailabilityCalculator.Stay;
import com.tys.channel.hotelrunner.HotelRunnerModels.DailyUpdate;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AvailabilityCalculatorTest {

    private static final LocalDate D0 = LocalDate.of(2026, 12, 1);

    @Test
    void countsFreeRoomsPerNightCheckOutDayIsFree() {
        Map<String, Set<Long>> rooms = Map.of("HR:1", Set.of(1L, 2L));
        List<Stay> stays = List.of(new Stay(1L, D0.plusDays(1), D0.plusDays(3)));

        Map<LocalDate, Integer> result = AvailabilityCalculator.compute(rooms, stays, D0, 5).get("HR:1");

        assertThat(result.get(D0)).isEqualTo(2);
        assertThat(result.get(D0.plusDays(1))).isEqualTo(1);
        assertThat(result.get(D0.plusDays(2))).isEqualTo(1);
        assertThat(result.get(D0.plusDays(3))).as("çıkış günü boş").isEqualTo(2);
        assertThat(result).hasSize(5);
    }

    @Test
    void sameDayStayOccupiesThatNightAndOtherTypesAreIndependent() {
        Map<String, Set<Long>> rooms = Map.of("HR:1", Set.of(1L), "HR:2", Set.of(2L, 3L));
        List<Stay> stays = List.of(
                new Stay(1L, D0, D0),
                new Stay(3L, D0.minusDays(4), D0.plusDays(1)),
                new Stay(99L, D0, D0.plusDays(2)));

        Map<String, Map<LocalDate, Integer>> result = AvailabilityCalculator.compute(rooms, stays, D0, 2);

        assertThat(result.get("HR:1").get(D0)).isZero();
        assertThat(result.get("HR:1").get(D0.plusDays(1))).isEqualTo(1);
        assertThat(result.get("HR:2").get(D0)).as("pencere öncesi başlayan konaklama").isEqualTo(1);
        assertThat(result.get("HR:2").get(D0.plusDays(1))).isEqualTo(2);
    }

    @Test
    void diffSendsOnlyChangedDaysAndZeroesUnmappedTypes() {
        Map<String, Map<LocalDate, Integer>> computed = Map.of("HR:1", Map.of(D0, 2, D0.plusDays(1), 1));
        Map<String, Map<LocalDate, Integer>> previous = new HashMap<>();
        previous.put("HR:1", Map.of(D0, 2, D0.plusDays(1), 2));
        previous.put("HR:9", Map.of(D0, 3, D0.plusDays(1), 0, D0.minusDays(1), 4));

        List<Change> changes = AvailabilityCalculator.diff(computed, previous, D0, 2);

        assertThat(changes).containsExactly(
                new Change("HR:1", D0.plusDays(1), 1),
                new Change("HR:9", D0, 0));
    }

    @Test
    void firstPushSendsEverything() {
        Map<String, Map<LocalDate, Integer>> computed = AvailabilityCalculator.compute(
                Map.of("HR:1", Set.of(1L)), List.of(), D0, 3);

        assertThat(AvailabilityCalculator.diff(computed, Map.of(), D0, 3)).hasSize(3);
    }

    @Test
    void chunksRespectNinetyDatesAndGroupByRoomType() {
        List<Change> changes = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            changes.add(new Change("HR:1", D0.plusDays(i), 1));
        }
        for (int i = 0; i < 50; i++) {
            changes.add(new Change("HR:2", D0.plusDays(i), 0));
        }

        List<List<Change>> chunks = AvailabilityCalculator.chunk(changes, AvailabilityCalculator.MAX_DATES_PER_REQUEST);

        assertThat(chunks).extracting(List::size).containsExactly(90, 90, 20);
        DailyUpdate second = AvailabilityCalculator.toRequest(chunks.get(1));
        assertThat(second.rooms()).extracting(room -> room.invCode()).containsExactly("HR:1", "HR:2");
        assertThat(second.rooms().get(0).dates()).hasSize(60);
        assertThat(second.rooms().get(1).dates().get(0).availability()).isEqualTo("0");
        assertThat(second.rooms().get(0).dates().get(0).date()).isEqualTo(D0.plusDays(90).toString());
    }
}
