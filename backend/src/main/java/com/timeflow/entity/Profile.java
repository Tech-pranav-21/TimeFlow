package com.timeflow.entity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
@Entity @Table(name="profiles") public class Profile {
  @Id @Column(name="user_id") public UUID userId;
  @OneToOne @MapsId @JoinColumn(name="user_id") public AppUser user;
  @Column(name="full_name",nullable=false) public String fullName=""; @Column(nullable=false) public String position="";
  public String role; @Column(name="main_goal",nullable=false,length=2000) public String mainGoal="";
  @Column(name="day_start",nullable=false) public String dayStart="08:00"; @Column(name="day_end",nullable=false) public String dayEnd="22:00";
  @Column(name="daily_goal_hours",nullable=false) public int dailyGoalHours=6; public Integer weeklyTargetHours; public String workStyle; public String avatarUrl;
  @Column(name="updated_at",nullable=false) public Instant updatedAt=Instant.now(); protected Profile(){} public Profile(AppUser u){user=u;}
}
