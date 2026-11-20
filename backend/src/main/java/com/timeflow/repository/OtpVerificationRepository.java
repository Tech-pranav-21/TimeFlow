package com.timeflow.repository;

import com.timeflow.entity.OtpVerification;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OtpVerificationRepository extends JpaRepository<OtpVerification, UUID> {

    Optional<OtpVerification> findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(
            String email, OtpVerification.Purpose purpose);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OtpVerification o WHERE LOWER(o.email) = LOWER(:email) AND o.purpose = :purpose ORDER BY o.createdAt DESC")
    List<OtpVerification> findTopForUpdate(
            @Param("email") String email,
            @Param("purpose") OtpVerification.Purpose purpose);

    List<OtpVerification> findAllByEmailIgnoreCaseAndPurpose(
            String email, OtpVerification.Purpose purpose);

    List<OtpVerification> findTop100ByVerifiedAtIsNotNullOrderByVerifiedAtDesc();

    List<OtpVerification> findTop100ByEmailContainingIgnoreCaseAndVerifiedAtIsNotNullOrderByVerifiedAtDesc(String email);

    @Modifying
    @Query("DELETE FROM OtpVerification o WHERE LOWER(o.email) = LOWER(:email) AND o.purpose = :purpose")
    void deleteByEmailIgnoreCaseAndPurpose(
            @Param("email") String email,
            @Param("purpose") OtpVerification.Purpose purpose);

    @Modifying
    @Query("DELETE FROM OtpVerification o WHERE o.expiresAt < :cutoff")
    int deleteByExpiresAtBefore(@Param("cutoff") java.time.Instant cutoff);
}
