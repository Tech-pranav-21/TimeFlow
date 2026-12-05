package com.timeflow.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(
    name = "holiday_entry_statuses",
    uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "holiday_entry_id", "holiday_date"})
)
public class HolidayEntryStatus {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "user_id")
    public AppUser user;

    @ManyToOne(optional = false)
    @JoinColumn(name = "holiday_entry_id")
    public HolidayScheduleEntry holidayEntry;

    @Column(name = "holiday_date", nullable = false)
    public LocalDate date;

    @Column(nullable = false, length = 20)
    public String status = "pending";

    @Column(name = "started_at")
    public Instant startedAt;

    @Column(name = "completed_at")
    public Instant completedAt;

    @Column(name = "execution_timing", length = 20)
    public String executionTiming;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt = Instant.now();

    public HolidayEntryStatus() {}

    public HolidayEntryStatus(AppUser user, HolidayScheduleEntry holidayEntry, LocalDate date, String status) {
        this.user = user;
        this.holidayEntry = holidayEntry;
        this.date = date;
        this.status = status;
        this.updatedAt = Instant.now();
    }
}
