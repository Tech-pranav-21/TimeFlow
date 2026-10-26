package com.timeflow.entity;
import jakarta.persistence.*; import java.util.UUID;
@Entity @Table(name="working_days",uniqueConstraints=@UniqueConstraint(columnNames={"user_id","day_of_week"})) public class WorkingDay {
 @Id @GeneratedValue(strategy=GenerationType.UUID) public UUID id; @ManyToOne(optional=false) @JoinColumn(name="user_id") public AppUser user; @Column(name="day_of_week",nullable=false) public int dayOfWeek;
 protected WorkingDay(){} public WorkingDay(AppUser u,int d){user=u;dayOfWeek=d;}
}
