package com.timeflow.entity;
import jakarta.persistence.*; import java.util.UUID;
@Entity @Table(name="holiday_schedule_entries") public class HolidayScheduleEntry {
 @Id @GeneratedValue(strategy=GenerationType.UUID) public UUID id; @ManyToOne(optional=false) @JoinColumn(name="schedule_id") public HolidaySchedule schedule; @Column(nullable=false) public String title; @Column(nullable=false,length=5) public String startTime; @Column(nullable=false,length=5) public String endTime; @ManyToOne @JoinColumn(name="category_id") public Category category; @Column(length=1000) public String description;
 @Column(name="schedule_type",nullable=false,length=20) public String scheduleType="personal";
 public UUID commitmentGroupId;
 protected HolidayScheduleEntry(){} public HolidayScheduleEntry(HolidaySchedule s,String t,String st,String en,Category c,String d){schedule=s;title=t;startTime=st;endTime=en;category=c;description=d;}
}
