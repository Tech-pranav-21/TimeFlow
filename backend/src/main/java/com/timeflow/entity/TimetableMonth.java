package com.timeflow.entity;
import jakarta.persistence.*; import java.time.Instant; import java.util.*;
@Entity @Table(name="timetable_months",uniqueConstraints=@UniqueConstraint(columnNames={"user_id","month","type"})) public class TimetableMonth {
 @Id @GeneratedValue(strategy=GenerationType.UUID) public UUID id; @ManyToOne(optional=false) @JoinColumn(name="user_id") public AppUser user;
 @Column(nullable=false,length=7) public String month; @Column(nullable=false,length=12) public String type="normal"; @Column(nullable=false) public boolean initialSetupCompleted=false; @Column(nullable=false) public Instant updatedAt=Instant.now();
 @OneToMany(mappedBy="timetableMonth",cascade=CascadeType.ALL,orphanRemoval=true) public List<WeekdayPattern> patterns=new ArrayList<>();
 @OneToMany(mappedBy="timetableMonth",cascade=CascadeType.ALL,orphanRemoval=true) public List<TimetableEntry> entries=new ArrayList<>();
 protected TimetableMonth(){} public TimetableMonth(AppUser u,String month){user=u;this.month=month;}
}
