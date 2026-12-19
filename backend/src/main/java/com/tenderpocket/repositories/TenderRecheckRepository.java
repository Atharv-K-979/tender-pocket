package com.tenderpocket.repositories;

import com.tenderpocket.models.TenderRecheck;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TenderRecheckRepository extends JpaRepository<TenderRecheck, Long> {
    List<TenderRecheck> findByTenderIdOrderByIdAsc(String tenderId);
    List<TenderRecheck> findByTenderIdAndStatusOrderByIdAsc(String tenderId, String status);
    void deleteByTenderId(String tenderId);
}
