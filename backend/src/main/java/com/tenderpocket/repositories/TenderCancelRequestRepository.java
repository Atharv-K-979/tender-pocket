package com.tenderpocket.repositories;

import com.tenderpocket.models.TenderCancelRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TenderCancelRequestRepository extends JpaRepository<TenderCancelRequest, Long> {
    List<TenderCancelRequest> findByTenderIdOrderByRequestedAtDesc(String tenderId);
    Optional<TenderCancelRequest> findFirstByTenderIdAndStatusOrderByRequestedAtDesc(String tenderId, String status);
    List<TenderCancelRequest> findByStatusOrderByRequestedAtDesc(String status);
    List<TenderCancelRequest> findAllByOrderByRequestedAtDesc();
    long countByStatus(String status);
}
