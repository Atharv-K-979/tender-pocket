package com.tenderpocket.cache;

import com.tenderpocket.models.Tender;
import com.tenderpocket.models.TenderApprovalRequest;
import com.tenderpocket.models.User;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import jakarta.persistence.PostUpdate;

/**
 * JPA entity listener that records committed changes in {@link DataVersion}.
 * Attached with {@code @EntityListeners} to every entity the read caches depend on.
 */
public class DataChangeListener {

    @PostPersist
    @PostUpdate
    @PostRemove
    public void onChange(Object entity) {
        if (entity instanceof User) {
            DataVersion.usersChangedAfterCommit();
        } else {
            // Only a tender row changes the tender list; approval requests and comments are not in it.
            String tenderId = entity instanceof Tender tender ? tender.getId() : null;
            String workflowTenderId = entity instanceof TenderApprovalRequest request ? request.getTenderId() : tenderId;
            DataVersion.tenderDataChangedAfterCommit(tenderId, entity instanceof Tender || entity instanceof TenderApprovalRequest, workflowTenderId);
        }
    }
}
