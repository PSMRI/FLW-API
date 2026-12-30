package com.iemr.flw.dto.iemr;

import jakarta.persistence.Column;
import jakarta.persistence.Transient;
import lombok.Data;

import java.sql.Timestamp;

@Data
public class IncentiveRecordDTO {

    private Long id;

    private Long activityId;

    private Long ashaId;

    private Long benId;

    private Long amount;

    private String name;

    private Timestamp startDate;

    private Timestamp endDate;

    private Timestamp createdDate;

    private String createdBy;

    private Timestamp updatedDate;

    private String updatedBy;

    private Boolean isEligible;

    private Boolean isDefaultActivity;

   private Integer approvalStatus;

    private Integer verifiedByUserId;

    private String  verifiedByUserName;

    private String activityDec;

    private String groupName;

    private String groupCategoryName;

    private String reason;

    private String otherReason;

    private Boolean isClaimed;

    private Timestamp approvalDate;

    private Timestamp calimedDate;

    private String supervisorRole;

    private Boolean isApproved;
    private String syncedBy;
    private Timestamp syncedDate;

    /** Proof documents of this incentive (one incentive can have many); empty when none. */
    private java.util.List<IncentiveRecordDocDTO> documents = new java.util.ArrayList<>();

    /**
     * Participants of the meeting the claim is for (Saas Bahu Sammelan, MAA meeting). Null, and left
     * out of the JSON, when the claim is not a meeting or no meeting is found.
     */
    private Integer participants;



}

