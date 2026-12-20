package com.tenderpocket.repositories;

import com.tenderpocket.models.TenderCorrigendumCheck;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TenderCorrigendumCheckRepository extends JpaRepository<TenderCorrigendumCheck, String> {

    /** What is needed to look a tender up on GeM. */
    interface Candidate {
        String getId();
        String getRefNo();
        String getOriginalUrl();
        String getDueDate();
        String getMisExecutive();
    }

    String CLOSED = "('not participating', 'non_participating', 'missed opportunity', 'won', 'awarded', 'lost', 'not awarded')";
    String NOBODY = "('', 'unassigned', 'not assigned', 'n/a', 'none', 'null', '-')";

    /** Every tender on GeM that somebody works on and that has no result yet. */
    @Query("SELECT t.id AS id, t.refNo AS refNo, t.originalUrl AS originalUrl, t.dueDate AS dueDate, t.misExecutive AS misExecutive "
            + "FROM Tender t LEFT JOIN TenderCorrigendumCheck c ON c.tenderId = t.id WHERE t.originalUrl LIKE '%gem.gov.in%' "
            + "AND LOWER(TRIM(COALESCE(t.misExecutive, ''))) NOT IN " + NOBODY + " "
            + "AND LOWER(TRIM(COALESCE(t.status, ''))) NOT IN " + CLOSED + " "
            + "AND COALESCE(t.currentStage, '') NOT IN ('WON', 'LOST', 'UNABLE_TO_SUBMIT') ORDER BY c.triedAt ASC NULLS FIRST, t.dueDate, t.id")
    List<Candidate> findAssignedOnGem();

    /** Tenders on GeM nobody is assigned to, with an end date from this day on; the longest untried first. */
    @Query("SELECT t.id AS id, t.refNo AS refNo, t.originalUrl AS originalUrl, t.dueDate AS dueDate, t.misExecutive AS misExecutive "
            + "FROM Tender t LEFT JOIN TenderCorrigendumCheck c ON c.tenderId = t.id WHERE t.originalUrl LIKE '%gem.gov.in%' "
            + "AND t.dueDate >= :from "
            + "AND LOWER(TRIM(COALESCE(t.misExecutive, ''))) IN " + NOBODY + " "
            + "AND LOWER(TRIM(COALESCE(t.status, ''))) NOT IN " + CLOSED + " "
            + "AND LOWER(TRIM(COALESCE(t.status, ''))) <> 'skipped' "
            + "ORDER BY c.triedAt ASC NULLS FIRST, t.dueDate, t.id")
    List<Candidate> findUnassignedOnGem(@Param("from") String from, Pageable limit);
}
