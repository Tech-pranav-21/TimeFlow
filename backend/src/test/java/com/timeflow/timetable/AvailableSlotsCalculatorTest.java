package com.timeflow.timetable;

import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AvailableSlotsCalculatorTest {

    @Test
    void emptyDayIsOneFreeSlot() {
        var result = AvailableSlotsCalculator.compute(LocalTime.of(8, 0), LocalTime.of(22, 0), List.of());
        assertEquals(0, result.occupied().size());
        assertEquals(1, result.free().size());
        assertEquals("08:00", result.free().get(0).startTime());
        assertEquals("22:00", result.free().get(0).endTime());
        assertEquals(14 * 60, result.totalFreeMinutes());
        assertEquals(0, result.totalOccupiedMinutes());
    }

    @Test
    void middleBlockSplitsFreeTime() {
        var occupied = List.of(new AvailableSlotsCalculator.OccupiedBlock("Study", "10:00", "12:00", "timetable", null));
        var result = AvailableSlotsCalculator.compute(LocalTime.of(8, 0), LocalTime.of(18, 0), occupied);
        assertEquals(2, result.free().size());
        assertEquals("08:00", result.free().get(0).startTime());
        assertEquals("10:00", result.free().get(0).endTime());
        assertEquals("12:00", result.free().get(1).startTime());
        assertEquals("18:00", result.free().get(1).endTime());
        assertEquals(120, result.totalOccupiedMinutes());
        assertEquals(8 * 60, result.totalFreeMinutes());
    }

    @Test
    void overlappingBlocksMergeForFreeGaps() {
        var occupied = List.of(
                new AvailableSlotsCalculator.OccupiedBlock("A", "09:00", "11:00", "timetable", null),
                new AvailableSlotsCalculator.OccupiedBlock("B", "10:00", "12:00", "task", null)
        );
        var result = AvailableSlotsCalculator.compute(LocalTime.of(8, 0), LocalTime.of(14, 0), occupied);
        assertEquals(2, result.occupied().size());
        assertEquals(180, result.totalOccupiedMinutes());
        assertEquals(2, result.free().size());
        assertEquals("08:00", result.free().get(0).startTime());
        assertEquals("09:00", result.free().get(0).endTime());
        assertEquals("12:00", result.free().get(1).startTime());
        assertEquals("14:00", result.free().get(1).endTime());
    }

    @Test
    void adjacentBlocksLeaveNoGap() {
        var occupied = List.of(
                new AvailableSlotsCalculator.OccupiedBlock("A", "09:00", "10:00", "timetable", null),
                new AvailableSlotsCalculator.OccupiedBlock("B", "10:00", "11:00", "timetable", null)
        );
        var result = AvailableSlotsCalculator.compute(LocalTime.of(9, 0), LocalTime.of(11, 0), occupied);
        assertEquals(0, result.free().size());
        assertEquals(120, result.totalOccupiedMinutes());
        assertEquals(0, result.totalFreeMinutes());
    }

    @Test
    void plusMinutesClampedDoesNotCrossMidnight() {
        assertEquals(LocalTime.of(23, 59), AvailableSlotsCalculator.plusMinutesClamped(LocalTime.of(23, 30), 120));
    }
}
