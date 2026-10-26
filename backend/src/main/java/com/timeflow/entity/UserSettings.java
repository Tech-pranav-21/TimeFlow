package com.timeflow.entity;
import jakarta.persistence.*; import java.util.UUID;
@Entity @Table(name="user_settings") public class UserSettings {
  @Id @Column(name="user_id") public UUID userId; @OneToOne @MapsId @JoinColumn(name="user_id") public AppUser user;
  public boolean timetableReminders=true, taskReminders=true, deadlineReminders=true, incompleteReminders=true;
  public int reminderTimingMinutes=15; public String deadlineReminderTiming="1 day before", timeFormat="24h", firstDayOfWeek="monday";
  public boolean askBeforeApplyingHolidaySchedule=true; public String theme="system"; public Integer defaultWorkDurationMinutes=60; public Boolean notificationsEnabled=true;
  public boolean workingDaysConfigured=false;
  protected UserSettings(){} public UserSettings(AppUser u){user=u;}
}
