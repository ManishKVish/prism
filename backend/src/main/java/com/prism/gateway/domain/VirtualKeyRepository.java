package com.prism.gateway.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface VirtualKeyRepository extends JpaRepository<VirtualKeyEntity, String> {

    Optional<VirtualKeyEntity> findByVirtualKeyAndStatus(String virtualKey, String status);

    List<VirtualKeyEntity> findAllByOrderByTeamAsc();
}
