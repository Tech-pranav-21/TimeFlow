package com.timeflow.entity;
import jakarta.persistence.*; import java.time.LocalDate; import java.util.UUID;
@Entity @Table(name="designated_holiday_dates",uniqueConstraints=@UniqueConstraint(columnNames={"user_id","holiday_date"})) public class DesignatedHolidayDate {
 @Id @GeneratedValue(strategy=GenerationType.UUID) public UUID id; @ManyToOne(optional=false) @JoinColumn(name="user_id") public AppUser user; @Column(name="holiday_date",nullable=false) public LocalDate date;
 protected DesignatedHolidayDate(){} public DesignatedHolidayDate(AppUser u,LocalDate d){user=u;date=d;}
}
