package com.tys.repository;

import com.tys.enums.ChannelReservationStatus;
import com.tys.model.ChannelReservation;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ChannelReservationRepository extends JpaRepository<ChannelReservation, Long> {

    Optional<ChannelReservation> findByCompanyIdAndHrNumber(Long companyId, String hrNumber);

    Optional<ChannelReservation> findByIdAndCompanyId(Long id, Long companyId);

    List<ChannelReservation> findAllByCompanyIdOrderByUpdatedAtDesc(Long companyId, Pageable pageable);

    long countByCompanyIdAndStatus(Long companyId, ChannelReservationStatus status);

    Optional<ChannelReservation> findFirstByCompanyIdAndReservationId(Long companyId, Long reservationId);

    @Modifying
    @Query("DELETE FROM ChannelReservation r WHERE r.companyId = :companyId")
    void deleteAllByCompanyId(@Param("companyId") Long companyId);
}
