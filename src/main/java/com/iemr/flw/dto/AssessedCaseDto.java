package com.iemr.flw.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.sql.Timestamp;

/**
 * A Clinical Specialist case (t_clinical_assessment_case) that the doctor has assessed at least once (case-level
 * fields only; outcome is that of the latest submitted assessment).
 * Reaches the camp DB through MMU-API down-sync; IDs are the central ones (the camp copy's CentralID).
 */
@Data
@NoArgsConstructor
public class AssessedCaseDto {
    private Long caseId;

    // Patient
    private Long beneficiaryId;
    private Long benRegId;
    private String firstName;
    private String lastName;
    private String gender;
    private Timestamp dob;
    private String phoneNo;
    private Integer villageId;
    private String villageName;

    // Case
    private Integer vanId;
    private Integer providerServiceMapId;
    /** PENDING_INITIAL, PENDING_RE_REVIEW, IN_REVIEW, COMPLETED, WITHDRAWN */
    private String status;
    /** Outcome of the latest submitted assessment. */
    private String outcome;
    private Boolean reasonAbnormalCxr;
    private Boolean reasonNoCxrHighRisk;
    private Boolean reasonChild;
    private String xrayState;
    private String naatState;
    private Boolean symptomatic;
    private Timestamp dateListed;
    private Timestamp completedDate;
    private Timestamp newEvidenceAt;
}
