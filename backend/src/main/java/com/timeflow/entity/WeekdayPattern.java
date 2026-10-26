package com.timeflow.entity;
import jakarta.persistence.*; import java.util.*;
@Entity @Table(name="weekday_patterns",uniqueConstraints=@UniqueConstraint(columnNames={"timetable_month_id","day_of_week"})) public class WeekdayPattern {
 @Id @GeneratedValue(strategy=GenerationType.UUID) public UUID id; @ManyToOne(optional=false) @JoinColumn(name="timetable_month_id") public TimetableMonth timetableMonth; @Column(name="day_of_week",nullable=false) public int dayOfWeek;
 @OneToMany(mappedBy="pattern",cascade=CascadeType.ALL,orphanRemoval=true) @OrderBy("startTime ASC") public List<PatternItem> items=new ArrayList<>(); protected WeekdayPattern(){} public WeekdayPattern(TimetableMonth m,int d){timetableMonth=m;dayOfWeek=d;}
}
