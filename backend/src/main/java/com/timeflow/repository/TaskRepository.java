package com.timeflow.repository; import com.timeflow.entity.Task; import org.springframework.data.jpa.repository.JpaRepository; import java.time.LocalDate; import java.util.*; public interface TaskRepository extends JpaRepository<Task,UUID>{List<Task> findByUserIdOrderByDateAscTimeAsc(UUID u);List<Task> findByUserIdAndDateBetween(UUID u,LocalDate a,LocalDate b);Optional<Task> findByIdAndUserId(UUID i,UUID u);
  // TIMEFLOW-FIX-30 Stage 6 (Admin User Activity & Usage): COUNT queries so the admin view never loads a user's rows.
  long countByUserId(UUID u);
  long countByUserIdAndStatus(UUID u,String status);
  long countByStatus(String status);
}
