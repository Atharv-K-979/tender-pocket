package com.tenderpocket.repositories;

import com.tenderpocket.models.TenderCorrection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface TenderCorrectionRepository extends JpaRepository<TenderCorrection, Long> {
    List<TenderCorrection> findByTenderIdOrderByIdDesc(String tenderId);
    List<TenderCorrection> findByTenderIdAndStatusIn(String tenderId, Collection<String> statuses);
    List<TenderCorrection> findByStatusOrderBySubmittedAtAsc(String status);
    void deleteByTenderId(String tenderId);
}
