package com.iemr.flw.dto.iemr;

import java.sql.Timestamp;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One proof document of an incentive (incentive_activity_doc), returned with the incentive. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class IncentiveRecordDocDTO {
    private Long id;
    /** incentive_activity_record.id the document belongs to. */
    private Long incentiveId;
    /** Form table it was copied from, or INCENTIVE_UPLOAD when uploaded on the incentive. */
    private String sourceTable;
    /** True when uploaded from the incentive screen (/incentive/update). */
    private Boolean uploaded;
    private Long benId;
    private String benName;
    /** The document as stored: Base64 image or file path. */
    private String doc;
    private Timestamp createdDate;
}
