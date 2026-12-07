package com.iemr.flw.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.sql.Timestamp;

/**
 * One retest the Clinical Specialist doctor asked the camp to do, that the camp has not ordered yet.
 * The request reaches the camp DB through MMU-API down-sync (t_clinical_assessment_retest_request).
 */
@Data
@NoArgsConstructor
public class PendingRetestDto {
    /** ID of the request on central (the camp copy's CentralID); the ID the doctor and central know. */
    private Long retestRequestId;
    /** XRAY or NAAT, as the doctor asked. */
    private String testType;
    /** The order type to pass to /diagnostic/order/push for this test. */
    private String orderType;
    private String reason;
    private Timestamp requestedAt;

    private Long beneficiaryId;
    private Long benRegId;
    private String firstName;
    private String lastName;
    private String gender;
    private Timestamp dob;
    private String phoneNo;
    private Integer villageId;
    private String villageName;

    private String doctorName;
    private String specialistType;
    private String assessmentOutcome;
    private java.sql.Date assessmentDate;
}
