package com.tys.repository;

import com.tys.model.MobileDevice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface MobileDeviceRepository extends JpaRepository<MobileDevice, Long> {

    Optional<MobileDevice> findByPushToken(String pushToken);

    List<MobileDevice> findByCompanyId(Long companyId);

    List<MobileDevice> findByCompanyIdOrderByLastSeenAtDesc(Long companyId);

    @Transactional
    long deleteByCompanyIdAndPushToken(Long companyId, String pushToken);

    @Transactional
    long deleteByPushTokenIn(Collection<String> pushTokens);
}
