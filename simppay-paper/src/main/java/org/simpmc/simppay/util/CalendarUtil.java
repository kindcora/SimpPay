package org.simpmc.simppay.util;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;

public class CalendarUtil {
    private static final DateTimeFormatter TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

    private static ZonedDateTime toZonedDateTime(long timestamp) {
        return Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault());
    }

    private static long endOfDayMillis(ZonedDateTime dateTime) {
        return dateTime.with(LocalTime.of(23, 59, 59, 999_000_000)).toInstant().toEpochMilli();
    }

    // Get first day of the week (Monday), at 0h
    public static long getFirstDayOfWeek(long timestamp) {
        return toZonedDateTime(timestamp)
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .with(LocalTime.MIN)
                .toInstant()
                .toEpochMilli();
    }

    // Get first day of the month, at 0h
    public static long getFirstDayOfMonth(long timestamp) {
        return toZonedDateTime(timestamp)
                .with(TemporalAdjusters.firstDayOfMonth())
                .with(LocalTime.MIN)
                .toInstant()
                .toEpochMilli();
    }

    // Get first day of the year, at 0h
    public static long getFirstDayOfYear(long timestamp) {
        return toZonedDateTime(timestamp)
                .with(TemporalAdjusters.firstDayOfYear())
                .with(LocalTime.MIN)
                .toInstant()
                .toEpochMilli();
    }

    // get 0h of the day
    public static long getFirstHourOfDay(long timestamp) {
        return toZonedDateTime(timestamp)
                .with(LocalTime.MIN)
                .toInstant()
                .toEpochMilli();
    }

    public static long getLastDayOfWeek(long timestamp) {
        return endOfDayMillis(
                toZonedDateTime(timestamp).with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        );
    }

    public static long getLastDayOfMonth(long timestamp) {
        return endOfDayMillis(
                toZonedDateTime(timestamp).with(TemporalAdjusters.lastDayOfMonth())
        );
    }

    public static long getLastDayOfYear(long timestamp) {
        return endOfDayMillis(
                toZonedDateTime(timestamp).with(TemporalAdjusters.lastDayOfYear())
        );
    }

    public static long getLastHourOfDay(long timestamp) {
        return endOfDayMillis(toZonedDateTime(timestamp));
    }

    public static String getFormattedTimestamp(long timestamp) {
        return TIMESTAMP_FORMATTER.format(toZonedDateTime(timestamp));
    }
}
