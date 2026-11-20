package com.timeflow.admin;

import com.timeflow.demo.DemoSessionPolicy;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.RoadmapTopicRepository;
import com.timeflow.repository.TaskRepository;
import com.timeflow.repository.TimeRecordRepository;
import com.timeflow.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class AdminAnalyticsService {

  private final UserRepository users;
  private final TaskRepository tasks;
  private final TimeRecordRepository timeRecords;
  private final RoadmapTopicRepository roadmapTopics;
  private final ZoneId zone;

  public AdminAnalyticsService(
      UserRepository users,
      TaskRepository tasks,
      TimeRecordRepository timeRecords,
      RoadmapTopicRepository roadmapTopics,
      @Value("${app.timezone:Asia/Kolkata}") String timezone) {
    this.users = users;
    this.tasks = tasks;
    this.timeRecords = timeRecords;
    this.roadmapTopics = roadmapTopics;
    this.zone = ZoneId.of(timezone);
  }

  public record DailyTrend(String date, String label, long count, long cumulative) {}
  public record MonthlyTrend(String month, String label, long count) {}
  public record StatusDistribution(long active, long temporarilyBanned, long disabled, long total) {}
  public record VerificationStats(long verified, long unverified, long total, double rate) {}
  public record UserActivityOverview(
      long totalUsers,
      long activeUsers,
      long inactiveUsers,
      long blockedUsers,
      long totalTasks,
      long completedTasks,
      long totalTrackedMinutes,
      long totalRoadmapTopics) {}
  public record DemoStats(
      long activeSessions,
      long sessionsToday,
      long sessionsThisWeek,
      long totalSessions) {}

  public record AnalyticsData(
      String range,
      List<DailyTrend> registrationTrends,
      List<MonthlyTrend> monthlyRegistrations,
      StatusDistribution statusDistribution,
      VerificationStats verificationStats,
      UserActivityOverview userActivityOverview,
      DemoStats demoStats) {}

  public AnalyticsData calculateAnalytics(String range, Instant now) {
    List<AppUser> allUsers = users.findAll();
    LocalDate today = now.atZone(zone).toLocalDate();
    int days = parseRangeDays(range);

    LocalDate startDate = (days > 0) ? today.minusDays(days - 1) : today.minusDays(29);
    Instant windowStart = startDate.atStartOfDay(zone).toInstant();
    Instant inactiveThreshold = now.minus(30, ChronoUnit.DAYS);

    long totalUsers = 0;
    long activeUsers = 0;
    long bannedUsers = 0;
    long disabledUsers = 0;
    long inactiveUsers = 0;
    long verifiedUsers = 0;
    long unverifiedUsers = 0;

    long activeDemo = 0;
    long demoToday = 0;
    long demoWeek = 0;
    long totalDemo = 0;

    Instant startOfToday = today.atStartOfDay(zone).toInstant();
    Instant startOfWeek = today.minusDays(6).atStartOfDay(zone).toInstant();

    // Map for daily counts
    Map<LocalDate, Long> dailyCounts = new HashMap<>();
    Map<String, Long> monthlyCounts = new LinkedHashMap<>();

    // Initialize daily map with 0s for the whole window
    int chartDays = (days > 0 && days <= 90) ? days : 30;
    LocalDate chartStart = today.minusDays(chartDays - 1);
    for (int i = 0; i < chartDays; i++) {
      dailyCounts.put(chartStart.plusDays(i), 0L);
    }

    // Initialize last 6 months
    DateTimeFormatter monthKeyFormat = DateTimeFormatter.ofPattern("yyyy-MM");
    DateTimeFormatter monthLabelFormat = DateTimeFormatter.ofPattern("MMM yyyy");
    for (int i = 5; i >= 0; i--) {
      LocalDate m = today.minusMonths(i);
      monthlyCounts.put(m.format(monthKeyFormat), 0L);
    }

    List<AppUser> nonDemoUsers = new ArrayList<>();

    for (AppUser u : allUsers) {
      if (u.isDemo) {
        totalDemo++;
        if (!DemoSessionPolicy.isExpired(u, now)) {
          activeDemo++;
        }
        if (u.createdAt != null && !u.createdAt.isBefore(startOfToday)) {
          demoToday++;
        }
        if (u.createdAt != null && !u.createdAt.isBefore(startOfWeek)) {
          demoWeek++;
        }
        continue;
      }

      nonDemoUsers.add(u);
      totalUsers++;

      String status = u.effectiveStatus(now);
      switch (status) {
        case "DISABLED" -> disabledUsers++;
        case "TEMPORARILY_BANNED" -> bannedUsers++;
        case "ACTIVE" -> activeUsers++;
      }

      if (u.emailVerified) {
        verifiedUsers++;
      } else {
        unverifiedUsers++;
      }

      boolean isInactive = u.lastLoginAt == null || u.lastLoginAt.isBefore(inactiveThreshold);
      if (isInactive) {
        inactiveUsers++;
      }

      if (u.createdAt != null) {
        LocalDate createdDate = u.createdAt.atZone(zone).toLocalDate();
        if (dailyCounts.containsKey(createdDate)) {
          dailyCounts.put(createdDate, dailyCounts.get(createdDate) + 1);
        }
        String monthKey = createdDate.format(monthKeyFormat);
        if (monthlyCounts.containsKey(monthKey)) {
          monthlyCounts.put(monthKey, monthlyCounts.get(monthKey) + 1);
        }
      }
    }

    // Sort non-demo users by createdAt asc to calculate cumulative curve
    nonDemoUsers.sort(Comparator.comparing(u -> u.createdAt != null ? u.createdAt : Instant.EPOCH));

    List<DailyTrend> registrationTrends = new ArrayList<>();
    DateTimeFormatter dayLabelFormat = DateTimeFormatter.ofPattern("MMM dd");

    for (int i = 0; i < chartDays; i++) {
      LocalDate d = chartStart.plusDays(i);
      Instant endOfDay = d.plusDays(1).atStartOfDay(zone).toInstant();
      long count = dailyCounts.getOrDefault(d, 0L);

      long cumulative = 0;
      for (AppUser u : nonDemoUsers) {
        if (u.createdAt != null && u.createdAt.isBefore(endOfDay)) {
          cumulative++;
        }
      }

      registrationTrends.add(new DailyTrend(
          d.toString(),
          d.format(dayLabelFormat),
          count,
          cumulative));
    }

    List<MonthlyTrend> monthlyTrends = new ArrayList<>();
    for (Map.Entry<String, Long> entry : monthlyCounts.entrySet()) {
      LocalDate monthDate = LocalDate.parse(entry.getKey() + "-01");
      monthlyTrends.add(new MonthlyTrend(
          entry.getKey(),
          monthDate.format(monthLabelFormat),
          entry.getValue()));
    }

    double verificationRate = totalUsers > 0
        ? Math.round((double) verifiedUsers * 1000.0 / totalUsers) / 10.0
        : 0.0;

    long totalTasks = tasks.count();
    long completedTasks = tasks.countByStatus("completed");
    Long trackedMinutesSum = timeRecords.sumTotalActualMinutes();
    long totalTrackedMinutes = trackedMinutesSum != null ? trackedMinutesSum : 0L;
    long totalTopics = roadmapTopics.count();

    return new AnalyticsData(
        range != null ? range : "30d",
        registrationTrends,
        monthlyTrends,
        new StatusDistribution(activeUsers, bannedUsers, disabledUsers, totalUsers),
        new VerificationStats(verifiedUsers, unverifiedUsers, totalUsers, verificationRate),
        new UserActivityOverview(
            totalUsers,
            activeUsers,
            inactiveUsers,
            bannedUsers + disabledUsers,
            totalTasks,
            completedTasks,
            totalTrackedMinutes,
            totalTopics),
        new DemoStats(activeDemo, demoToday, demoWeek, totalDemo));
  }

  private int parseRangeDays(String range) {
    if (range == null) return 30;
    return switch (range.trim().toLowerCase()) {
      case "7d" -> 7;
      case "14d" -> 14;
      case "90d" -> 90;
      case "all", "1y", "365d" -> 90; // capped at 90 daily points for charts
      default -> 30;
    };
  }
}
