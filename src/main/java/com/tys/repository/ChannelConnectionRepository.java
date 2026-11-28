package com.tys.repository;

import com.tys.model.ChannelConnection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ChannelConnectionRepository extends JpaRepository<ChannelConnection, Long> {

    Optional<ChannelConnection> findByCompanyId(Long companyId);

    Optional<ChannelConnection> findByHrId(String hrId);

    List<ChannelConnection> findAllByEnabledTrue();

    void deleteByCompanyId(Long companyId);
}
