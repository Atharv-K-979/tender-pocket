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
    /** Only a link to the bid document gives the bid number GeM's corrigendum list needs (see GeMScraperService). */
    String BID_LINK = "LOWER(t.originalUrl) LIKE '%gem.gov.in/showbiddocument/%'";

    /** Every tender on GeM that somebody works on and that has no result yet. */
    @Query("SELECT t.id AS id, t.refNo AS refNo, t.originalUrl AS originalUrl, t.dueDate AS dueDate, t.misExecutive AS misExecutive "
            + "FROM Tender t LEFT JOIN TenderCorrigendumCheck c ON c.tenderId = t.id WHERE " + BID_LINK + " "
            + "AND LOWER(TRIM(COALESCE(t.misExecutive, ''))) NOT IN " + NOBODY + " "
            + "AND LOWER(TRIM(COALESCE(t.status, ''))) NOT IN " + CLOSED + " "
            + "AND COALESCE(t.currentStage, '') NOT IN ('WON', 'LOST', 'UNABLE_TO_SUBMIT') ORDER BY c.triedAt ASC NULLS FIRST, t.dueDate, t.id")
    List<Candidate> findAssignedOnGem();

    /**
     * Tenders on GeM nobody is assigned to, with an end date from "from" on. The longest untried first; among those
     * tried equally long ago (or never), the open ones before the ended ones, the soonest to end first.
     */
    @Query("SELECT t.id AS id, t.refNo AS refNo, t.originalUrl AS originalUrl, t.dueDate AS dueDate, t.misExecutive AS misExecutive "
            + "FROM Tender t LEFT JOIN TenderCorrigendumCheck c ON c.tenderId = t.id WHERE " + BID_LINK + " "
            + "AND t.dueDate >= :from "
            + "AND LOWER(TRIM(COALESCE(t.misExecutive, ''))) IN " + NOBODY + " "
            + "AND LOWER(TRIM(COALESCE(t.status, ''))) NOT IN " + CLOSED + " "
            + "AND LOWER(TRIM(COALESCE(t.status, ''))) <> 'skipped' "
            + "ORDER BY c.triedAt ASC NULLS FIRST, CASE WHEN t.dueDate >= :today THEN 0 ELSE 1 END, t.dueDate, t.id")
    List<Candidate> findUnassignedOnGem(@Param("from") String from, @Param("today") String today, Pageable limit);
}
