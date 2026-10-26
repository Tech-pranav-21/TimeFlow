package com.timeflow.entity;
import jakarta.persistence.*; import java.time.Instant; import java.util.UUID;
@Entity @Table(name="categories", uniqueConstraints=@UniqueConstraint(columnNames={"user_id","name"})) public class Category {
 @Id @GeneratedValue(strategy=GenerationType.UUID) public UUID id; @ManyToOne(optional=false) @JoinColumn(name="user_id") public AppUser user;
 @Column(nullable=false,length=80) public String name; @Column(nullable=false,length=20) public String color; public String icon; @Column(nullable=false) public Instant createdAt=Instant.now();
 protected Category(){} public Category(AppUser u,String name,String color,String icon){user=u;this.name=name;this.color=color;this.icon=icon;}
}
