package com.timeflow.entity;
import jakarta.persistence.*; import java.time.Instant; import java.util.*;
@Entity @Table(name="holiday_schedules") public class HolidaySchedule {
 @Id @GeneratedValue(strategy=GenerationType.UUID) public UUID id; @ManyToOne(optional=false) @JoinColumn(name="user_id",unique=true) public AppUser user; @Column(nullable=false) public String title="Holiday timetable"; @Column(nullable=false) public Instant updatedAt=Instant.now(); @OneToMany(mappedBy="schedule",cascade=CascadeType.ALL,orphanRemoval=true) public List<HolidayScheduleEntry> entries=new ArrayList<>(); protected HolidaySchedule(){} public HolidaySchedule(AppUser u){user=u;}
}
