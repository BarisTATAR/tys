package com.tys.repository;

import com.tys.model.ChannelInventoryState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

@Repository
public interface ChannelInventoryStateRepository extends JpaRepository<ChannelInventoryState, Long> {

    List<ChannelInventoryState> findAllByCompanyId(Long companyId);

    @Modifying
    @Query("DELETE FROM ChannelInventoryState s WHERE s.companyId = :companyId")
    void deleteAllByCompanyId(@Param("companyId") Long companyId);

    @Modifying
    @Query("DELETE FROM ChannelInventoryState s WHERE s.stayDate < :before")
    int deleteAllByStayDateBefore(@Param("before") LocalDate before);
}
