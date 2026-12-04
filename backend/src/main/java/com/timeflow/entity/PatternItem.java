package com.timeflow.entity;
import jakarta.persistence.*; import java.util.UUID;
@Entity @Table(name="weekday_pattern_items") public class PatternItem {
 @Id @GeneratedValue(strategy=GenerationType.UUID) public UUID id; @ManyToOne(optional=false) @JoinColumn(name="pattern_id") public WeekdayPattern pattern; @Column(nullable=false) public String title; @Column(name="start_time",nullable=false,length=5) public String startTime; @Column(name="end_time",nullable=false,length=5) public String endTime; @ManyToOne @JoinColumn(name="category_id") public Category category; @Column(length=1000) public String description;
 @Column(name="schedule_type",nullable=false,length=20) public String scheduleType="personal";
 public UUID commitmentGroupId;
 protected PatternItem(){} public PatternItem(WeekdayPattern p,String t,String s,String e,Category c,String d){pattern=p;title=t;startTime=s;endTime=e;category=c;description=d;}
}
