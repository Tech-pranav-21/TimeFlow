package com.timeflow.timetable;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure gap-finding for GET /api/timetable/available-slots.
 * Occupied blocks come from the caller's timetable/holiday/task data;
 * this class only merges overlaps and returns free intervals inside the day window.
 */
public final class AvailableSlotsCalculator {
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    public record OccupiedBlock(String title, String startTime, String endTime, String type, String categoryId) {}

    public record FreeSlot(String startTime, String endTime, int durationMinutes, String label) {}

    public record Result(List<OccupiedBlock> occupied, List<FreeSlot> free, int totalOccupiedMinutes, int totalFreeMinutes) {}

    private AvailableSlotsCalculator() {}

    public static Result compute(LocalTime dayStart, LocalTime dayEnd, List<OccupiedBlock> occupied) {
        LocalTime start = dayStart == null ? LocalTime.of(8, 0) : dayStart;
        LocalTime end = dayEnd == null ? LocalTime.of(22, 0) : dayEnd;
        if (!start.isBefore(end)) {
            start = LocalTime.of(8, 0);
            end = LocalTime.of(22, 0);
        }

        List<OccupiedBlock> sorted = occupied.stream()
                .filter(b -> parse(b.startTime) != null && parse(b.endTime) != null)
                .filter(b -> parse(b.startTime).isBefore(parse(b.endTime)))
                .sorted(Comparator.comparing((OccupiedBlock b) -> parse(b.startTime))
                        .thenComparing(b -> parse(b.endTime)))
                .toList();

        int windowStart = minutes(start);
        int windowEnd = minutes(end);
        List<int[]> merged = merge(sorted, windowStart, windowEnd);

        int occupiedMinutes = 0;
        for (int[] iv : merged) {
            occupiedMinutes += iv[1] - iv[0];
        }

        List<FreeSlot> free = new ArrayList<>();
        int cursor = windowStart;
        for (int[] iv : merged) {
            if (iv[0] > cursor) {
                addFree(free, cursor, iv[0]);
            }
            cursor = Math.max(cursor, iv[1]);
        }
        if (cursor < windowEnd) {
            addFree(free, cursor, windowEnd);
        }

        int freeMinutes = free.stream().mapToInt(FreeSlot::durationMinutes).sum();
        return new Result(sorted, free, occupiedMinutes, freeMinutes);
    }

    public static LocalTime parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String t = raw.trim();
        if (t.length() >= 5) {
            try {
                return LocalTime.parse(t.substring(0, 5), HH_MM);
            } catch (DateTimeParseException ignored) {
                // fall through
            }
        }
        try {
            return LocalTime.parse(t);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public static String format(LocalTime t) {
        return t.format(HH_MM);
    }

    public static LocalTime plusMinutesClamped(LocalTime start, int minutes) {
        if (minutes <= 0) {
            return start;
        }
        int end = Math.min(minutes(start) + minutes, (23 * 60) + 59);
        return time(end);
    }

    private static List<int[]> merge(List<OccupiedBlock> sorted, int windowStart, int windowEnd) {
        List<int[]> merged = new ArrayList<>();
        for (OccupiedBlock b : sorted) {
            int s = Math.max(minutes(parse(b.startTime)), windowStart);
            int e = Math.min(minutes(parse(b.endTime)), windowEnd);
            if (e <= s) {
                continue;
            }
            if (merged.isEmpty() || merged.get(merged.size() - 1)[1] < s) {
                merged.add(new int[]{s, e});
            } else {
                int[] last = merged.get(merged.size() - 1);
                last[1] = Math.max(last[1], e);
            }
        }
        return merged;
    }

    private static void addFree(List<FreeSlot> free, int startMin, int endMin) {
        int duration = endMin - startMin;
        if (duration <= 0) {
            return;
        }
        LocalTime s = time(startMin);
        LocalTime e = time(endMin);
        String start = format(s);
        String end = format(e);
        free.add(new FreeSlot(start, end, duration, start + "–" + end + " free"));
    }

    private static int minutes(LocalTime t) {
        return t.getHour() * 60 + t.getMinute();
    }

    private static LocalTime time(int minutesFromMidnight) {
        int m = Math.max(0, Math.min(minutesFromMidnight, (23 * 60) + 59));
        return LocalTime.of(m / 60, m % 60);
    }
}
