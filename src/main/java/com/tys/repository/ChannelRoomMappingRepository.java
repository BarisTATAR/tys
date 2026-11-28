package com.tys.repository;

import com.tys.model.ChannelRoomMapping;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ChannelRoomMappingRepository extends JpaRepository<ChannelRoomMapping, Long> {

    List<ChannelRoomMapping> findAllByCompanyIdOrderByInvCodeAscIdAsc(Long companyId);

    @Modifying
    @Query("DELETE FROM ChannelRoomMapping m WHERE m.companyId = :companyId")
    void deleteAllByCompanyId(@Param("companyId") Long companyId);

    @Modifying
    @Query("DELETE FROM ChannelRoomMapping m WHERE m.roomId = :roomId")
    void deleteAllByRoomId(@Param("roomId") Long roomId);
}
