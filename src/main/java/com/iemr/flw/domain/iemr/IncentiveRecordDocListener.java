package com.iemr.flw.domain.iemr;

import com.iemr.flw.service.impl.IncentiveDocService;
import jakarta.persistence.PostPersist;

/**
 * When a new incentive record is saved, copies the images of the form it came from into
 * incentive_activity_doc and sets isEligible (after the save commits, so the form is saved too).
 */
public class IncentiveRecordDocListener {

    @PostPersist
    public void afterInsert(IncentiveActivityRecord record) {
        IncentiveDocService.afterInsert(record.getId());
    }
}
