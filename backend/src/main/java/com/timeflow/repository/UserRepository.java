package com.timeflow.repository; import com.timeflow.entity.*; import org.springframework.data.jpa.repository.JpaRepository; import org.springframework.data.jpa.repository.Modifying; import org.springframework.data.jpa.repository.Query; import org.springframework.data.repository.query.Param; import org.springframework.transaction.annotation.Transactional; import java.util.*;
public interface UserRepository extends JpaRepository<AppUser,UUID>{
  Optional<AppUser> findByEmailIgnoreCase(String email);
  Optional<AppUser> findByUsernameIgnoreCase(String username);
  Optional<AppUser> findByEmailIgnoreCaseOrUsernameIgnoreCase(String email,String username);
  // TIMEFLOW-FIX-30 Stage 2: Admin User Management list/search. Newest-first, matching the
  // ordering convention already used for other admin-facing/owned lists in this project
  // (e.g. RoadmapRepository#findByUserIdOrderByCreatedAtDesc).
  List<AppUser> findAllByOrderByCreatedAtDesc();
  List<AppUser> findByEmailContainingIgnoreCaseOrUsernameContainingIgnoreCaseOrderByCreatedAtDesc(String email,String username);
  List<AppUser> findByDisabledFalse();
  // TIMEFLOW-FIX-30 Stage 3: every current demo session, so DemoSessionCleanupService can check
  // each one against DemoSessionPolicy directly instead of duplicating that policy as JPQL.
  List<AppUser> findByIsDemoTrue();
  // TIMEFLOW-FIX-30 Stage 8: end ONE demo session (Admin Demo Management). A single guarded DELETE:
  // the "is_demo = true" test is part of the statement itself, so (a) it can never remove a normal
  // account, whatever id it is given, and (b) there is no gap between "check it is a demo" and "delete
  // it" for anything to slip through. Every user-owned table's user_id foreign key is ON DELETE CASCADE
  // (V1, V6), so exactly that session's data goes with it - the same effect as DemoSessionCleanupService's
  // users.delete(...). Returns the number of rows removed: 0 means "no such demo session (any more)" -
  // never created, already ended, already swept, or not a demo account. Once the DELETE commits, the
  // demo's token is dead: JwtAuthenticationFilter finds no user for it. (Ending a session by marking it
  // expired instead would NOT be safe: the filter re-saves a stale copy of the row on every demo request
  // and could silently put the old expiry back. A deleted row cannot be revived by that.)
  @Transactional
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from AppUser u where u.id = :id and u.isDemo = true")
  int deleteDemoSessionById(@Param("id") UUID id);
}
