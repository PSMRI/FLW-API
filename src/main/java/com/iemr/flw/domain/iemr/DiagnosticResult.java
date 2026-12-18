package com.iemr.flw.domain.iemr;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.sql.Timestamp;

@Entity
@Table(name = "tb_diagnostic_result", schema = "db_iemr",
        uniqueConstraints = @UniqueConstraint(columnNames = {"external_order_id", "result_type"}))
@Data
public class DiagnosticResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "diagnostic_order_id")
    private Long diagnosticOrderId;

    @Column(name = "external_order_id", length = 100)
    private String externalOrderId;

    // Which test this row holds (DiagnosticResultType): the order's own test, or MDR_RIF.
    @Column(name = "result_type", length = 20)
    private String resultType;

    @Column(name = "beneficiary_id")
    private Long beneficiaryId;

    @Column(name = "provider_status", length = 20)
    private String providerStatus;

    @Column(name = "result_summary", columnDefinition = "TEXT")
    private String resultSummary;

    @Column(name = "raw_response_json", columnDefinition = "LONGTEXT")
    private String rawResponseJson;

    @Column(name = "tb_presence")
    private Boolean tbPresence;

    @Column(name = "tb_confidence")
    private Double tbConfidence;

    @Column(name = "drug_resistance_presence")
    private Boolean drugResistancePresence;

    // The device that ran this test: for X-ray, the camp's configured X-ray device (diagnostic.xray.device-id);
    // for MTB / MDR_RIF, the TrueNat machine's TruelabId from that test's vendor report. Null until known.
    @Column(name = "device_id", length = 100)
    private String deviceId;

    @Column(name = "created_by")
    private String createdBy;

    @CreationTimestamp
    @Column(name = "created_date", updatable = false)
    private Timestamp createdDate;

    @Column(name = "modified_by")
    private String modifiedBy;

    @UpdateTimestamp
    @Column(name = "last_mod_date")
    private Timestamp lastModDate;

    @Column(name = "deleted")
    private Boolean deleted = false;

    // Van sync columns — present in the DB table but were never mapped here, so
    // VanID/VanSerialNo could never be populated for this entity regardless of
    // what the service layer did.
    @Column(name = "vanID")
    private Integer vanID;

    @Column(name = "parkingPlaceID")
    private Integer parkingPlaceID;

    @Column(name = "vanSerialNo", updatable = false)
    private Long vanSerialNo;

    @Column(name = "synced_by")
    private String syncedBy;

    @org.hibernate.annotations.CreationTimestamp
    @Column(name = "synced_date")
    private Timestamp syncedDate;
}
