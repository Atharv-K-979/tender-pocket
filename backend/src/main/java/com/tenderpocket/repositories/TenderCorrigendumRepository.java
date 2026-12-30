package com.tenderpocket.repositories;

import com.tenderpocket.models.TenderCorrigendum;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TenderCorrigendumRepository extends JpaRepository<TenderCorrigendum, Long> {
    /** Newest first. */
    List<TenderCorrigendum> findByTenderIdOrderByPublishedAtDescIdDesc(String tenderId);

    boolean existsByTenderIdAndStatus(String tenderId, String status);

    /** Waiting corrigenda of the tenders somebody works on. Unassigned ones are asked on their own page only. */
    @Query("SELECT c FROM TenderCorrigendum c, Tender t WHERE t.id = c.tenderId AND c.status = 'WAITING' "
            + "AND t.misExecutive IS NOT NULL AND t.misExecutive <> '' ORDER BY c.publishedAt DESC, c.id DESC")
    List<TenderCorrigendum> findWaitingOfAssignedTenders();

    void deleteByTenderId(String tenderId);
}
