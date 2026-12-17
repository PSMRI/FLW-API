package com.iemr.flw.domain.iemr;

import jakarta.persistence.*;
import lombok.Data;

import java.sql.Timestamp;

/**
 * An image or file uploaded on the form an incentive came from (meeting photos, MDSR / CDR files,
 * kit photos, MPA file, MCP card, ANC file, campaign photos), kept with the incentive record and
 * its beneficiary. One row per document; filled by IncentiveDocService.
 */
@Entity
@Data
@Table(name = "incentive_activity_doc", schema = "db_iemr")
public class IncentiveActivityDoc {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "incentive_record_id", nullable = false)
    private Long incentiveRecordId;

    @Column(name = "activity_id")
    private Long activityId;

    @Column(name = "asha_id")
    private Integer ashaId;

    @Column(name = "ben_id")
    private Long benId;

    @Column(name = "ben_name")
    private String benName;

    /** Form table the document was taken from. */
    @Column(name = "source_table")
    private String sourceTable;

    /** The document as stored on the form (Base64 image or file path). */
    @Lob
    @Column(name = "doc", columnDefinition = "LONGTEXT")
    private String doc;

    @Column(name = "created_date")
    private Timestamp createdDate;
}
