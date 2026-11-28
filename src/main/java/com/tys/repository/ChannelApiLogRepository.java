package com.tys.repository;

import com.tys.model.ChannelApiLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface ChannelApiLogRepository extends JpaRepository<ChannelApiLog, Long> {

    List<ChannelApiLog> findAllByCompanyIdOrderByIdDesc(Long companyId, Pageable pageable);

    @Modifying
    @Query("DELETE FROM ChannelApiLog l WHERE l.createdAt < :before")
    int deleteAllByCreatedAtBefore(@Param("before") LocalDateTime before);

    @Modifying
    @Query("DELETE FROM ChannelApiLog l WHERE l.companyId = :companyId")
    void deleteAllByCompanyId(@Param("companyId") Long companyId);
}
