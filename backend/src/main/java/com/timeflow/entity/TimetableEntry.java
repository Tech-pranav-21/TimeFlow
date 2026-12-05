package com.timeflow.entity;
import jakarta.persistence.*; import java.time.Instant; import java.time.LocalDate; import java.util.UUID;
@Entity @Table(name="timetable_entries",uniqueConstraints=@UniqueConstraint(columnNames={"timetable_month_id","entry_date","start_time","title"})) public class TimetableEntry {
 @Id @GeneratedValue(strategy=GenerationType.UUID) public UUID id; @ManyToOne(optional=false) @JoinColumn(name="timetable_month_id") public TimetableMonth timetableMonth; @Column(name="entry_date",nullable=false) public LocalDate date; @Column(name="day_of_week",nullable=false) public int dayOfWeek;
 @Column(nullable=false) public String title; @Column(name="start_time",nullable=false,length=5) public String startTime; @Column(name="end_time",nullable=false,length=5) public String endTime; @ManyToOne @JoinColumn(name="category_id") public Category category; @Column(length=1000) public String description; @Column(nullable=false) public boolean isOverride=false;
 @Column(name="schedule_type",nullable=false,length=20) public String scheduleType="personal";
 @Column(nullable=false,length=20) public String status="pending";
 @Column(name="started_at") public Instant startedAt;
 @Column(name="completed_at") public Instant completedAt;
 @Column(name="execution_timing",length=20) public String executionTiming;
 public UUID taskId, learningAreaId, roadmapTopicId, patternItemId, commitmentGroupId;
 protected TimetableEntry(){} public TimetableEntry(TimetableMonth m,LocalDate date,String t,String s,String e,Category c,String d,boolean override){timetableMonth=m;this.date=date;dayOfWeek=date.getDayOfWeek().getValue()%7;title=t;startTime=s;endTime=e;category=c;description=d;isOverride=override;}
}
