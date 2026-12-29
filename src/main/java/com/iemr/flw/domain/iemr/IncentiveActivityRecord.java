package com.iemr.flw.domain.iemr;

import lombok.Data;

import jakarta.persistence.*;

import javax.management.MXBean;
import java.sql.Timestamp;

@Entity
@EntityListeners(IncentiveRecordDocListener.class)
@Table(name = "incentive_activity_record", schema = "db_iemr")
@Data
public class IncentiveActivityRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "activity_id")
    private Long activityId;

    @Column(name = "asha_id")
    private Integer ashaId;

    @Column(name = "ben_id")
    private Long benId;

    @Column(name = "amount")
    private Long amount;

    @Column(name = "name")
    private String name;

    @Column(name = "start_date")
    private Timestamp startDate;

    @Column(name = "end_date")
    private Timestamp endDate;

    @Column(name = "created_date")
    private Timestamp createdDate;

    @Column(name = "created_by")
    private String createdBy;

    @Column(name = "updated_date")
    private Timestamp updatedDate;

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "is_eligible",columnDefinition = "tinyint(1) default 1")
    private Boolean isEligible=true;

    @Column(name = "is_default_activity",columnDefinition = "tinyint(1) default 0")
    private Boolean isDefaultActivity = false;

    @Column(name = "approval_status",columnDefinition = "int default 102")
     Integer approvalStatus = 102;

    @Column(name = "verifiedBy_userId")
    private Integer verifiedByUserId;

    @Column(name = "verifiedBy_userName")
    private String  verifiedByUserName;

    @Column(name = "reason")
    private String reason;

    @Column(name = "other_reason")
    private String otherReason;

    @Column(name = "is_claimed",columnDefinition = "tinyint(1) default 0")
    private Boolean isClaimed = false;

    @Column(name = "approval_date")
    private Timestamp approvalDate;

    @Column(name = "calimed_date")
    private Timestamp calimedDate;

    @Transient
    private String supervisorRole;

    @Transient
    private String activityDec;

    @Transient
    private String groupName;

    @Transient String groupCategoryName;

    @Column(name = "is_approved")
    private Boolean isApproved = false;

    @PrePersist
    @PreUpdate
    private void applyDefaults() {
        if (isApproved == null) {
            isApproved = false;
        }
    }

    @Column(name = "synced_by")
    private String syncedBy;

    @org.hibernate.annotations.CreationTimestamp
    @Column(name = "synced_date")
    private Timestamp syncedDate;
}
