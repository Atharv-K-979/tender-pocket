package com.tenderpocket.repositories;

import com.tenderpocket.models.TenderCorrigendumRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TenderCorrigendumRequestRepository extends JpaRepository<TenderCorrigendumRequest, Long> {
    List<TenderCorrigendumRequest> findByTenderIdOrderByIdDesc(String tenderId);
    List<TenderCorrigendumRequest> findByStatusOrderByIdDesc(String status);
    void deleteByTenderId(String tenderId);
}
