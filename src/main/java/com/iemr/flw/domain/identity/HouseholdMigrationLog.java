package com.iemr.flw.domain.identity;

import com.google.gson.annotations.Expose;
import jakarta.persistence.*;
import lombok.Data;

import java.sql.Timestamp;

/**
 * FLW-1250: one row per Migrant In / Migrant Out change of a household (written by Identity-API
 * when the household syncs; never updated or deleted).
 */
@Entity
@Table(name = "i_household_migration_log", schema = "db_identity")
@Data
public class HouseholdMigrationLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Expose
    @Column(name = "migrationLogID")
    private Long migrationLogID;

    @Expose
    @Column(name = "houseoldId")
    private Long houseoldId;

    /** MIGRANT_IN or MIGRANT_OUT. */
    @Expose
    @Column(name = "migrationStatus")
    private String migrationStatus;

    /** Migrant In date, or Date of moving out. */
    @Expose
    @Column(name = "statusDate")
    private Timestamp statusDate;

    @Expose
    @Column(name = "changedBy")
    private String changedBy;

    @Expose
    @Column(name = "changedDate", insertable = false, updatable = false)
    private Timestamp changedDate;

    @Expose
    @Column(name = "ProviderServiceMapID")
    private Integer providerServiceMapID;

    @Expose
    @Column(name = "VanID")
    private Integer vanID;

    @Expose
    @Column(name = "ParkingPlaceID")
    private Integer parkingPlaceID;
}
