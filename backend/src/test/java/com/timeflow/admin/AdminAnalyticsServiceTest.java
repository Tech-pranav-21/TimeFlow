package com.timeflow.admin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.timeflow.entity.AppUser;
import com.timeflow.repository.RoadmapTopicRepository;
import com.timeflow.repository.TaskRepository;
import com.timeflow.repository.TimeRecordRepository;
import com.timeflow.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

class AdminAnalyticsServiceTest {

  private UserRepository users;
  private TaskRepository tasks;
  private TimeRecordRepository timeRecords;
  private RoadmapTopicRepository roadmapTopics;
  private AdminAnalyticsService analyticsService;

  @BeforeEach
  void setUp() {
    users = mock(UserRepository.class);
    tasks = mock(TaskRepository.class);
    timeRecords = mock(TimeRecordRepository.class);
    roadmapTopics = mock(RoadmapTopicRepository.class);
    analyticsService = new AdminAnalyticsService(users, tasks, timeRecords, roadmapTopics, "Asia/Kolkata");
  }

  @Test
  void calculatesAnalyticsWithEmptyDatabase() {
    when(users.findAll()).thenReturn(List.of());
    when(tasks.count()).thenReturn(0L);
    when(tasks.countByStatus("completed")).thenReturn(0L);
    when(timeRecords.sumTotalActualMinutes()).thenReturn(null);
    when(roadmapTopics.count()).thenReturn(0L);

    AdminAnalyticsService.AnalyticsData data = analyticsService.calculateAnalytics("30d", Instant.now());
    assertNotNull(data);
    assertEquals("30d", data.range());
    assertEquals(0, data.statusDistribution().total());
    assertEquals(0, data.verificationStats().total());
    assertEquals(0, data.userActivityOverview().totalUsers());
    assertEquals(0, data.userActivityOverview().totalTrackedMinutes());
    assertEquals(30, data.registrationTrends().size());
  }

  @Test
  void calculatesAnalyticsWithUsers() {
    Instant now = Instant.now();
    AppUser u1 = new AppUser("alice@example.com", "alice", "hash", true);
    u1.createdAt = now.minus(5, ChronoUnit.DAYS);
    u1.lastLoginAt = now.minus(1, ChronoUnit.DAYS);

    AppUser u2 = new AppUser("bob@example.com", "bob", "hash", false);
    u2.createdAt = now.minus(10, ChronoUnit.DAYS);
    u2.lastLoginAt = null; // inactive

    AppUser u3 = new AppUser("charlie@example.com", "charlie", "hash", true);
    u3.createdAt = now.minus(20, ChronoUnit.DAYS);
    u3.disabled = true;

    AppUser demo = new AppUser("demo@timeflow.demo", "demo", "hash");
    demo.isDemo = true;
    demo.createdAt = now;

    when(users.findAll()).thenReturn(List.of(u1, u2, u3, demo));
    when(tasks.count()).thenReturn(25L);
    when(tasks.countByStatus("completed")).thenReturn(15L);
    when(timeRecords.sumTotalActualMinutes()).thenReturn(360L);
    when(roadmapTopics.count()).thenReturn(8L);

    AdminAnalyticsService.AnalyticsData data = analyticsService.calculateAnalytics("30d", now);
    assertEquals(3, data.statusDistribution().total());
    assertEquals(2, data.statusDistribution().active());
    assertEquals(1, data.statusDistribution().disabled());
    assertEquals(2, data.verificationStats().verified());
    assertEquals(1, data.verificationStats().unverified());
    assertEquals(66.7, data.verificationStats().rate(), 0.1);
    assertEquals(2, data.userActivityOverview().inactiveUsers());
    assertEquals(25, data.userActivityOverview().totalTasks());
    assertEquals(15, data.userActivityOverview().completedTasks());
    assertEquals(360, data.userActivityOverview().totalTrackedMinutes());
    assertEquals(1, data.demoStats().totalSessions());
  }
}
