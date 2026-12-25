package org.simpmc.simppay.util;

import org.junit.jupiter.api.Test;

import java.time.*;

import static org.junit.jupiter.api.Assertions.*;

class CalendarUtilTest {

    @Test
    void weekMonthYearDayBoundariesAlwaysBracketTimestampProperly() {
        ZoneId zone = ZoneId.systemDefault();
        LocalDateTime[] samples = new LocalDateTime[]{
                LocalDateTime.of(2024, 2, 29, 12, 30, 0), // Leap day
                LocalDateTime.of(2025, 2, 28, 23, 59, 59), // Non-leap end of Feb
                LocalDateTime.of(2025, 1, 1, 0, 0, 0), // New Year start
                LocalDateTime.of(2025, 12, 31, 23, 59, 59), // Year end
                LocalDateTime.of(2026, 12, 21, 8, 15, 0), // Monday
                LocalDateTime.of(2026, 12, 27, 22, 45, 0) // Sunday
        };

        for (LocalDateTime sample : samples) {
            long ts = sample.atZone(zone).toInstant().toEpochMilli();

            long dayStart = CalendarUtil.getFirstHourOfDay(ts);
            long dayEnd = CalendarUtil.getLastHourOfDay(ts);
            assertTrue(dayStart <= ts && ts <= dayEnd, "Day bounds failed for " + sample);

            long weekStart = CalendarUtil.getFirstDayOfWeek(ts);
            long weekEnd = CalendarUtil.getLastDayOfWeek(ts);
            assertTrue(weekStart <= ts && ts <= weekEnd, "Week bounds failed for " + sample);
            assertEquals(DayOfWeek.MONDAY, Instant.ofEpochMilli(weekStart).atZone(zone).getDayOfWeek());
            assertEquals(DayOfWeek.SUNDAY, Instant.ofEpochMilli(weekEnd).atZone(zone).getDayOfWeek());

            long monthStart = CalendarUtil.getFirstDayOfMonth(ts);
            long monthEnd = CalendarUtil.getLastDayOfMonth(ts);
            assertTrue(monthStart <= ts && ts <= monthEnd, "Month bounds failed for " + sample);
            assertEquals(1, Instant.ofEpochMilli(monthStart).atZone(zone).getDayOfMonth());

            long yearStart = CalendarUtil.getFirstDayOfYear(ts);
            long yearEnd = CalendarUtil.getLastDayOfYear(ts);
            assertTrue(yearStart <= ts && ts <= yearEnd, "Year bounds failed for " + sample);
            assertEquals(Month.JANUARY, Instant.ofEpochMilli(yearStart).atZone(zone).getMonth());
            assertEquals(Month.DECEMBER, Instant.ofEpochMilli(yearEnd).atZone(zone).getMonth());
            assertEquals(31, Instant.ofEpochMilli(yearEnd).atZone(zone).getDayOfMonth());
        }
    }
}
