package com.iemr.flw.repo.iemr;


import com.iemr.flw.domain.iemr.IncentiveActivityRecord;
import jakarta.persistence.Column;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

@Repository
public interface IncentiveRecordRepo extends JpaRepository<IncentiveActivityRecord, Long> {

    @Query(value = """
            SELECT *
            FROM db_iemr.incentive_activity_record r
            WHERE r.activity_id = :id
              AND r.ben_id = :benId
              AND r.asha_id = :ashaId
              AND MONTH(r.start_date) = MONTH(:createdDate)
              AND YEAR(r.start_date) = YEAR(:createdDate)
            LIMIT 1
            """, nativeQuery = true)
    IncentiveActivityRecord findRecordByActivityIdCreatedDateBenId(
            @Param("id") Long id,
            @Param("createdDate") Timestamp createdDate,
            @Param("benId") Long benId,
            @Param("ashaId") Integer ashaId);


    Optional<IncentiveActivityRecord> findById(Long id);

    /**
     * Incentive records of a beneficiary whose documents come from her ANC visit (t_anc_visit:
     * file_path / MCP card, abortion photos), to re-copy them when the ANC visit is saved again.
     */
    @Query(value = """
            SELECT r.id
            FROM db_iemr.incentive_activity_record r
            JOIN db_iemr.m_incentive_activity a ON a.id = r.activity_id
            WHERE r.ben_id = :benId
              AND a.activity_name IN ('ANC_REGISTRATION_1ST_TRIM', 'FULL_ANC', 'EPMSMA_HRP_IDENTIFIED',
                                      'COMPREHENSIVE_ABORTION_CARE', 'FP_PAIUCD', 'FP_IUCD')
            """, nativeQuery = true)
    List<Long> findAncDocRecordIdsByBenId(@Param("benId") Long benId);

    /** Records of an activity for a beneficiary and ASHA whose start date falls in [from, to). */
    @Query("SELECT COUNT(r) FROM IncentiveActivityRecord r WHERE r.activityId = :activityId AND r.benId = :benId "
            + "AND r.ashaId = :ashaId AND r.startDate >= :from AND r.startDate < :to")
    long countRecordsOfBenInPeriod(@Param("activityId") Long activityId, @Param("benId") Long benId,
            @Param("ashaId") Integer ashaId, @Param("from") Timestamp from, @Param("to") Timestamp to);

    @Query("SELECT record FROM IncentiveActivityRecord record WHERE record.ashaId = :ashaId ORDER BY record.id DESC")
    List<IncentiveActivityRecord> findRecordsByAshaOrderByIdDesc(@Param("ashaId") Integer ashaId);

    @Query("SELECT r.activityId FROM IncentiveActivityRecord r WHERE r.activityId IN :activityIds AND r.benId = :benId AND r.ashaId = :ashaId AND r.createdDate >= :startOfMonth AND r.createdDate < :startOfNextMonth")
    List<Long> findExistingActivityIdsByMonth(@Param("activityIds") List<Long> activityIds, @Param("benId") Long benId, @Param("ashaId") Integer ashaId, @Param("startOfMonth") Timestamp startOfMonth, @Param("startOfNextMonth") Timestamp startOfNextMonth);

    @Query("SELECT r.benId, r.startDate FROM IncentiveActivityRecord r WHERE r.activityId = :activityId AND r.ashaId = :ashaId")
    List<Object[]> findBenIdAndStartDateByActivityIdAndAshaId(@Param("activityId") Long activityId, @Param("ashaId") Integer ashaId);

    @Query("SELECT r FROM IncentiveActivityRecord r WHERE r.ashaId = :ashaId AND r.isClaimed = true AND r.createdDate >= :startDate AND r.createdDate < :endDate")
    List<IncentiveActivityRecord> findClaimedRecordsByAshaAndCreatedDateRange(@Param("ashaId") Integer ashaId, @Param("startDate") Timestamp startDate, @Param("endDate") Timestamp endDate);

    @Query("SELECT r FROM IncentiveActivityRecord r WHERE r.ashaId = :ashaId AND r.activityId = :activityId AND r.createdDate >= :startDate AND r.createdDate < :endDate")
    List<IncentiveActivityRecord> findRecordsByAshaAndActivityAndCreatedDateRange(@Param("ashaId") Integer ashaId, @Param("activityId") Long activityId, @Param("startDate") Timestamp startDate, @Param("endDate") Timestamp endDate);


    @Query(value = """
            SELECT *
            FROM incentive_activity_record
            WHERE activity_id = :activityId
              AND ben_id = :benId
              AND asha_id = :ashaId
              AND created_date >= :startOfMonth
              AND created_date < :startOfNextMonth
            ORDER BY created_date DESC
            LIMIT 1
            """, nativeQuery = true)
    IncentiveActivityRecord findRecordByActivityIdCreatedDateBenId(
            @Param("activityId") Long activityId,
            @Param("benId") Long benId,
            @Param("ashaId") Integer ashaId,
            @Param("startOfMonth") Timestamp startOfMonth,
            @Param("startOfNextMonth") Timestamp startOfNextMonth
    );

    @Query("select record from IncentiveActivityRecord record where record.ashaId = :ashaId and record.startDate >= :fromDate and record.startDate <= :toDate and record.endDate >= :fromDate and record.endDate <= :toDate ")
    List<IncentiveActivityRecord> findRecordsByAsha(@Param("ashaId") Integer ashaId, @Param("fromDate") Timestamp fromDate, @Param("toDate") Timestamp toDate);


    @Query("SELECT DISTINCT record FROM IncentiveActivityRecord record WHERE record.ashaId = :ashaId")
    Page<IncentiveActivityRecord> findRecordsByAsha(@Param("ashaId") Integer ashaId, Pageable pageable);

    @Query("SELECT DISTINCT record FROM IncentiveActivityRecord record WHERE record.ashaId = :ashaId")
    List<IncentiveActivityRecord> findRecordsByAsha(@Param("ashaId") Integer ashaId);

    @Query("SELECT " +
            "SUM(CASE WHEN record.approvalStatus = 101 THEN 1 ELSE 0 END), " +
            "SUM(CASE WHEN record.approvalStatus = 102 THEN 1 ELSE 0 END), " +
            "SUM(CASE WHEN record.approvalStatus = 103 THEN 1 ELSE 0 END), " +
            "SUM(CASE WHEN record.approvalStatus = 105 THEN 1 ELSE 0 END) " +
            "FROM IncentiveActivityRecord record " +
            "WHERE record.ashaId = :ashaId " +
            "AND record.isClaimed = true " +
            "AND record.createdDate >= :startDate " +
            "AND record.createdDate < :endDate")
    List<Object[]> getStatusCountByAshaId(
            @Param("ashaId") Integer ashaId,
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate);


    @Query("SELECT " +
            "SUM(CASE WHEN record.approvalStatus = 101 THEN 1 ELSE 0 END), " +
            "SUM(CASE WHEN record.approvalStatus = 102 THEN 1 ELSE 0 END), " +
            "SUM(CASE WHEN record.approvalStatus = 103 THEN 1 ELSE 0 END), " +
            "SUM(CASE WHEN record.approvalStatus IN (102,105) THEN 1 ELSE 0 END) " +
            "FROM IncentiveActivityRecord record " +
            "WHERE record.ashaId = :ashaId " +
            "AND record.isClaimed = true " +
            "AND record.createdDate >= :startDate " +
            "AND record.createdDate < :endDate")
    List<Object[]> getStatusCountByAshaIdANM(
            @Param("ashaId") Integer ashaId,
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate);

    @Query("""
            SELECT
                SUM(CASE WHEN record.approvalStatus = 101 THEN 1 ELSE 0 END),
                SUM(CASE WHEN record.approvalStatus = 102 THEN 1 ELSE 0 END),
                SUM(CASE WHEN record.approvalStatus = 103 THEN 1 ELSE 0 END),
                SUM(CASE WHEN record.approvalStatus IN (101,105) THEN 1 ELSE 0 END)
            FROM IncentiveActivityRecord record
            WHERE record.ashaId = :ashaId
            AND record.isClaimed = true
            AND record.isDefaultActivity = true
            AND record.createdDate >= :startDate
            AND record.createdDate < :endDate
            """)
    List<Object[]> getStatusCountByAshaIdOfDefaultActivity(
            @Param("ashaId") Integer ashaId,
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate);

    // Assam ASHA Supervisor: same counts as above, default + non-default activities.
    @Query("""
            SELECT
                SUM(CASE WHEN record.approvalStatus = 101 THEN 1 ELSE 0 END),
                SUM(CASE WHEN record.approvalStatus = 102 THEN 1 ELSE 0 END),
                SUM(CASE WHEN record.approvalStatus = 103 THEN 1 ELSE 0 END),
                SUM(CASE WHEN record.approvalStatus IN (101,105) THEN 1 ELSE 0 END)
            FROM IncentiveActivityRecord record
            WHERE record.ashaId = :ashaId
            AND record.isClaimed = true
            AND record.createdDate >= :startDate
            AND record.createdDate < :endDate
            """)
    List<Object[]> getStatusCountByAshaIdOfAllActivity(
            @Param("ashaId") Integer ashaId,
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate);


    @Query("""
            SELECT
                SUM(CASE WHEN record.approvalStatus = 101 THEN 1 ELSE 0 END),
                SUM(CASE WHEN record.approvalStatus = 102 THEN 1 ELSE 0 END),
                SUM(CASE WHEN record.approvalStatus = 103 THEN 1 ELSE 0 END),
                SUM(CASE WHEN record.approvalStatus IN (101,105) THEN 1 ELSE 0 END)
            FROM IncentiveActivityRecord record
            WHERE record.ashaId = :ashaId
            AND record.isClaimed = false
            AND record.createdDate >= :startDate
            AND record.createdDate < :endDate
            """)
    List<Object[]> getStatusUnclaimedCountByAshaId(
            @Param("ashaId") Integer ashaId,
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate);


    @Query("SELECT COALESCE(SUM(record.amount), 0) " +
            "FROM IncentiveActivityRecord record " +
            "JOIN IncentiveActivity master ON record.activityId = master.id " +
            "WHERE record.ashaId = :ashaId " +
            "AND master.state = :stateCode " +
            "AND record.isClaimed = true " +
            "AND record.startDate >= :fromDate " +
            "AND record.endDate <= :toDate " +
            "AND (:approvalStatus = 0 OR record.approvalStatus = :approvalStatus)")
    Long getTotalAmountByAsha(
            @Param("ashaId") Integer ashaId,
            @Param("fromDate") Timestamp fromDate,
            @Param("toDate") Timestamp toDate,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("stateCode") Integer stateCode);


    @Query("""
                SELECT COALESCE(SUM(record.amount), 0)
                FROM IncentiveActivityRecord record
                JOIN IncentiveActivity master ON record.activityId = master.id
                WHERE record.ashaId = :ashaId
                  AND master.state = :stateCode
                  AND record.isClaimed = true
                  AND record.startDate >= :fromDate
                  AND record.endDate <= :toDate
                  AND (
                        :approvalStatus = 0
                        OR (
                            :approvalStatus = 102
                            AND record.approvalStatus IN (102, 105)
                        )
                        OR (
                            :approvalStatus <> 102
                            AND record.approvalStatus = :approvalStatus
                        )
                  )
            """)
    Long getTotalAmountByAshaANM(
            @Param("ashaId") Integer ashaId,
            @Param("fromDate") Timestamp fromDate,
            @Param("toDate") Timestamp toDate,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("stateCode") Integer stateCode
    );

    @Query("""
                SELECT COALESCE(SUM(record.amount), 0)
                FROM IncentiveActivityRecord record
                JOIN IncentiveActivity master ON record.activityId = master.id
                WHERE record.ashaId = :ashaId
                  AND master.state = :stateCode
                  AND record.isClaimed = true
                  AND record.isDefaultActivity = false
                  AND record.startDate >= :fromDate
                  AND record.endDate <= :toDate
                  AND (
                        :approvalStatus = 0
                        OR (
                            :approvalStatus = 102
                            AND record.approvalStatus IN (102, 105)
                        )
                        OR (
                            :approvalStatus <> 102
                            AND record.approvalStatus = :approvalStatus
                        )
                  )
            """)
    Long getTotalAmountByAshaANMbeforeClaimedHour(
            @Param("ashaId") Integer ashaId,
            @Param("fromDate") Timestamp fromDate,
            @Param("toDate") Timestamp toDate,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("stateCode") Integer stateCode
    );

    @Query("SELECT COALESCE(SUM(record.amount), 0) " +
            "FROM IncentiveActivityRecord record " +
            "JOIN IncentiveActivity master ON record.activityId = master.id " +
            "WHERE record.ashaId = :ashaId " +
            "AND master.state = :stateCode " +
            "AND record.isClaimed = true " +
            "AND record.isDefaultActivity = true " +
            "AND record.startDate >= :fromDate " +
            "AND record.endDate <= :toDate " +
            "AND (" +
            "     :approvalStatus = 0 " +
            "     OR (:approvalStatus IN (101,105) AND record.approvalStatus IN (101,105)) " +
            "     OR (:approvalStatus NOT IN (101,105) AND record.approvalStatus = :approvalStatus)" +
            ")")
    Long getDefaultActivityTotalAmountByAsha(
            @Param("ashaId") Integer ashaId,
            @Param("fromDate") Timestamp fromDate,
            @Param("toDate") Timestamp toDate,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("stateCode") Integer stateCode);

    // Assam ASHA Supervisor: same total as above, default + non-default activities.
    @Query("SELECT COALESCE(SUM(record.amount), 0) " +
            "FROM IncentiveActivityRecord record " +
            "JOIN IncentiveActivity master ON record.activityId = master.id " +
            "WHERE record.ashaId = :ashaId " +
            "AND master.state = :stateCode " +
            "AND record.isClaimed = true " +
            "AND record.startDate >= :fromDate " +
            "AND record.endDate <= :toDate " +
            "AND (" +
            "     :approvalStatus = 0 " +
            "     OR (:approvalStatus IN (101,105) AND record.approvalStatus IN (101,105)) " +
            "     OR (:approvalStatus NOT IN (101,105) AND record.approvalStatus = :approvalStatus)" +
            ")")
    Long getAllActivityTotalAmountByAshaForSupervisor(
            @Param("ashaId") Integer ashaId,
            @Param("fromDate") Timestamp fromDate,
            @Param("toDate") Timestamp toDate,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("stateCode") Integer stateCode);


    @Query("SELECT record " +
            "FROM IncentiveActivityRecord record " +
            "WHERE record.ashaId = :ashaId " +
            "AND record.isClaimed = true " +
            "AND record.startDate <= :toDate " +
            "AND record.isDefaultActivity = true " +
            "AND record.endDate >= :fromDate")
    List<IncentiveActivityRecord> getDefalutRecordsByAsha(
            @Param("ashaId") Integer ashaId,
            @Param("fromDate") Timestamp fromDate,
            @Param("toDate") Timestamp toDate);

    @Query("SELECT record " +
            "FROM IncentiveActivityRecord record " +
            "WHERE record.ashaId = :ashaId " +
            "AND record.isClaimed = true " +
            "AND record.startDate <= :toDate " +
            "AND record.endDate >= :fromDate")
    List<IncentiveActivityRecord> getRecordsByAsha(
            @Param("ashaId") Integer ashaId,
            @Param("fromDate") Timestamp fromDate,
            @Param("toDate") Timestamp toDate);

    @Modifying
    @Transactional
    @Query("UPDATE IncentiveActivityRecord iar "
            + "SET iar.approvalStatus = :approvalStatus, "
            + "iar.verifiedByUserId = :ashaSupervisorUserId, "
            + "iar.reason = NULL, "
            + "iar.otherReason = NULL, "
            + "iar.approvalDate = :approvalDate, "
            + "iar.verifiedByUserName = :ashaSupervisorUserName "
            + "WHERE iar.ashaId = :ashaId "
            + "AND iar.isClaimed = true "
            + "AND iar.createdDate >= :startDate "
            + "AND iar.createdDate < :endDate")
    int updateApprovalStatusByAshaAndDateRange(
            @Param("ashaId") Integer ashaId,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate,
            @Param("approvalDate") Timestamp approvalDate,
            @Param("ashaSupervisorUserId") Integer ashaSupervisorUserId,
            @Param("ashaSupervisorUserName") String ashaSupervisorUserName);

    @Modifying
    @Transactional
    @Query("UPDATE IncentiveActivityRecord iar "
            + "SET iar.approvalStatus = :approvalStatus, "
            + "iar.verifiedByUserId = :ashaSupervisorUserId, "
            + "iar.reason = NULL, "
            + "iar.otherReason = NULL, "
            + "iar.approvalDate = :approvalDate, "
            + "iar.verifiedByUserName = :ashaSupervisorUserName "
            + "WHERE iar.id = :incentiveId "
            + "AND iar.ashaId = :ashaId "
            + "AND iar.isClaimed = true")
    int updateApprovalStatusByIncentiveId(
            @Param("incentiveId") Long incentiveId,
            @Param("ashaId") Integer ashaId,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("approvalDate") Timestamp approvalDate,
            @Param("ashaSupervisorUserId") Integer ashaSupervisorUserId,
            @Param("ashaSupervisorUserName") String ashaSupervisorUserName);


    @Modifying
    @Transactional
    @Query("""
            UPDATE IncentiveActivityRecord iar
            SET iar.approvalStatus = :approvalStatus,
                iar.verifiedByUserId = :ashaSupervisorUserId,
                iar.reason = NULL,
                iar.otherReason = NULL,
                iar.approvalDate = :approvalDate,
                iar.verifiedByUserName = :ashaSupervisorUserName
            WHERE iar.id IN :incentiveIds
              AND iar.ashaId = :ashaId
              AND iar.isClaimed = true
            """)
    int updateApprovalStatusByIncentiveIds(
            @Param("incentiveIds") List<Long> incentiveIds,
            @Param("ashaId") Integer ashaId,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("approvalDate") Timestamp approvalDate,
            @Param("ashaSupervisorUserId") Integer ashaSupervisorUserId,
            @Param("ashaSupervisorUserName") String ashaSupervisorUserName
    );


    @Modifying
    @Transactional
    @Query("""
            UPDATE IncentiveActivityRecord iar
            SET
                iar.approvalStatus = :approvalStatus,
                iar.verifiedByUserId = :ashaSupervisorUserId,
                iar.verifiedByUserName = :ashaSupervisorUserName,
                iar.approvalDate = :approvalDate,
                iar.reason = NULL,
                iar.otherReason = NULL
            WHERE iar.ashaId = :ashaId
            AND iar.isClaimed = true
            AND iar.createdDate >= :startDate
            AND iar.createdDate < :endDate
            """)
    int updateApprovalStatusByAshaAndDateRangeForDefaultActivity(
            @Param("ashaId") Integer ashaId,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate,
            @Param("approvalDate") Timestamp approvalDate,
            @Param("ashaSupervisorUserId") Integer ashaSupervisorUserId,
            @Param("ashaSupervisorUserName") String ashaSupervisorUserName
    );

    @Modifying
    @Transactional
    @Query("""
            UPDATE IncentiveActivityRecord iar
            SET
                iar.approvalStatus = :approvalStatus,
                iar.verifiedByUserId = :ashaSupervisorUserId,
                iar.verifiedByUserName = :ashaSupervisorUserName,
                iar.approvalDate = :approvalDate,
                iar.reason = NULL,
                iar.otherReason = NULL
            WHERE iar.id = :incentiveId
            AND iar.ashaId = :ashaId
            AND iar.isClaimed = true
            """)
    int updateApprovalStatusByIncentiveIdForDefaultActivity(
            @Param("incentiveId") Long incentiveId,
            @Param("ashaId") Integer ashaId,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("approvalDate") Timestamp approvalDate,
            @Param("ashaSupervisorUserId") Integer ashaSupervisorUserId,
            @Param("ashaSupervisorUserName") String ashaSupervisorUserName
    );

    @Modifying
    @Transactional
    @Query("""
            UPDATE IncentiveActivityRecord iar
            SET iar.approvalStatus = :approvalStatus,
                iar.verifiedByUserId = :ashaSupervisorUserId,
                iar.verifiedByUserName = :ashaSupervisorUserName,
                iar.approvalDate = :approvalDate,
                iar.reason = NULL,
                iar.otherReason = NULL
            WHERE iar.id IN :incentiveIds
              AND iar.ashaId = :ashaId
              AND iar.isClaimed = true
              AND iar.isDefaultActivity = true
            """)
    int updateApprovalStatusByIncentiveIdsForDefaultActivity(
            @Param("incentiveIds") List<Long> incentiveIds,
            @Param("ashaId") Integer ashaId,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("approvalDate") Timestamp approvalDate,
            @Param("ashaSupervisorUserId") Integer ashaSupervisorUserId,
            @Param("ashaSupervisorUserName") String ashaSupervisorUserName
    );


    @Modifying
    @Transactional
    @Query("""
            UPDATE IncentiveActivityRecord iar
            SET iar.approvalStatus = :approvalStatus,
                iar.verifiedByUserId = :ashaSupervisorUserId,
                iar.verifiedByUserName = :ashaSupervisorUserName,
                iar.approvalDate = :approvalDate,
                iar.reason = NULL,
                iar.otherReason = NULL
            WHERE iar.id IN :incentiveIds
              AND iar.ashaId = :ashaId
              AND iar.isClaimed = true
            """)
    int updateApprovalStatusByIncentiveIdsForDefaultActivityForAnm(
            @Param("incentiveIds") List<Long> incentiveIds,
            @Param("ashaId") Integer ashaId,
            @Param("approvalStatus") Integer approvalStatus,
            @Param("approvalDate") Timestamp approvalDate,
            @Param("ashaSupervisorUserId") Integer ashaSupervisorUserId,
            @Param("ashaSupervisorUserName") String ashaSupervisorUserName
    );

    @Modifying
    @Transactional
    @Query("UPDATE IncentiveActivityRecord iar "
            + "SET iar.approvalStatus = :status, "
            + "iar.verifiedByUserId = :ashaSupervisorUserId, "
            + "iar.reason = :reason, "
            + "iar.otherReason = :otherReason, "
            + "iar.approvalDate = :approvalDate, "
            + "iar.verifiedByUserName = :ashaSupervisorUserName "
            + "WHERE iar.isClaimed = true "
            + "AND iar.ashaId = :ashaId")
    int updateApprovalStatusById(
            @Param("status") Integer status,
            @Param("ashaId") Integer ashaId,
            @Param("ashaSupervisorUserId") Integer ashaSupervisorUserId,
            @Param("ashaSupervisorUserName") String ashaSupervisorUserName,
            @Param("reason") String reason,
            @Param("approvalDate") Timestamp approvalDate,
            @Param("otherReason") String otherReason
    );

    @Modifying
    @Transactional
    @Query("UPDATE IncentiveActivityRecord iar "
            + "SET iar.approvalStatus = :status, "
            + "iar.verifiedByUserId = :ashaSupervisorUserId, "
            + "iar.reason = :reason, "
            + "iar.otherReason = :otherReason, "
            + "iar.approvalDate = :approvalDate, "
            + "iar.verifiedByUserName = :ashaSupervisorUserName "
            + "WHERE iar.isClaimed = true "
            + "AND iar.id = :incentiveId "
            + "AND iar.ashaId = :ashaId")
    int updateApprovalStatusByIdAndIncentiveId(
            @Param("status") Integer status,
            @Param("ashaId") Integer ashaId,
            @Param("ashaSupervisorUserId") Integer ashaSupervisorUserId,
            @Param("ashaSupervisorUserName") String ashaSupervisorUserName,
            @Param("reason") String reason,
            @Param("approvalDate") Timestamp approvalDate,
            @Param("otherReason") String otherReason,
            @Param("incentiveId") Long incentiveId
    );


    @Modifying
    @Transactional
    @Query("""
            UPDATE IncentiveActivityRecord iar
            SET iar.approvalStatus = :status,
                iar.verifiedByUserId = :ashaSupervisorUserId,
                iar.verifiedByUserName = :ashaSupervisorUserName,
                iar.reason = :reason,
                iar.otherReason = :otherReason,
                iar.approvalDate = :approvalDate
            WHERE iar.id IN :incentiveIds
              AND iar.ashaId = :ashaId
              AND iar.isClaimed = true
            """)
    int updateApprovalStatusByIdsAndIncentiveIds(
            @Param("status") Integer status,
            @Param("ashaId") Integer ashaId,
            @Param("ashaSupervisorUserId") Integer ashaSupervisorUserId,
            @Param("ashaSupervisorUserName") String ashaSupervisorUserName,
            @Param("reason") String reason,
            @Param("approvalDate") Timestamp approvalDate,
            @Param("otherReason") String otherReason,
            @Param("incentiveIds") List<Long> incentiveIds
    );

    @Modifying
    @Transactional
    @Query("UPDATE IncentiveActivityRecord iar "
            + "SET iar.isClaimed = :isClaimed, "
            + "iar.calimedDate = :calimedDate, "
            + "iar.approvalStatus = 102 "
            + "WHERE iar.ashaId = :ashaId "
            + "AND iar.createdDate >= :startDate "
            + "AND iar.createdDate < :endDate")
    int updateClaimStatusByAshaAndDateRange(
            @Param("ashaId") Integer ashaId,
            @Param("isClaimed") Boolean isClaimed,
            @Param("calimedDate") Timestamp calimedDate,
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate
    );

    @Query("SELECT DISTINCT iar.ashaId FROM IncentiveActivityRecord iar " +
            "WHERE iar.calimedDate >= :startDate " +
            "AND iar.calimedDate < :endDate " +
            "AND iar.isClaimed = true " +
            "AND iar.approvalStatus = 101")
    List<Integer> findDistinctAshaIdsByDateRange(
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate
    );

    @Query("SELECT iar FROM IncentiveActivityRecord iar " +
            "WHERE iar.ashaId = :ashaId " +
            "AND iar.calimedDate >= :startDate " +
            "AND iar.calimedDate < :endDate " +
            "AND iar.isClaimed = true " +
            "AND iar.approvalStatus = 101")
    List<IncentiveActivityRecord> findClaimedApprovedRecordsByAshaAndDateRange(
            @Param("ashaId") Integer ashaId,
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate
    );

    // RecordRepo — existing records batch mein fetch karo
    @Query("SELECT r FROM IncentiveActivityRecord r " +
            "WHERE r.activityId = :activityId " +
            "AND r.benId IN :benIds " +
            "AND r.ashaId = :ashaId")
    List<IncentiveActivityRecord> findExistingRecords(
            @Param("activityId") Long activityId,
            @Param("benIds") List<Long> benIds,
            @Param("ashaId") Integer ashaId
    );

    @Query("SELECT r FROM IncentiveActivityRecord r WHERE r.ashaId = :ashaId " +
            "AND r.calimedDate >= :startDate AND r.calimedDate < :endDate " +
            "AND (:approvalStatus = 0 OR r.approvalStatus = :approvalStatus)")
    List<IncentiveActivityRecord> getRecordsBySuperVisor(
            @Param("ashaId") Integer ashaId,
            @Param("startDate") Timestamp startDate,
            @Param("endDate") Timestamp endDate,
            @Param("approvalStatus") Integer approvalStatus);

    @Modifying
    @Transactional
    @Query("UPDATE IncentiveActivityRecord iar "
            + "SET iar.isClaimed = :isClaimed, "
            + "iar.calimedDate = :calimedDate, "
            + "iar.approvalStatus = 102 "
            + "WHERE iar.ashaId = :ashaId "
            + "AND iar.id = :incentiveId ")
    int updateClaimStatusByAshaAndIncentiveIds(
            @Param("ashaId") Integer ashaId,
            @Param("isClaimed") Boolean isClaimed,
            @Param("calimedDate") Timestamp calimedDate,
            @Param("incentiveId") Long incentiveId
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("""
                UPDATE IncentiveActivityRecord iar
                SET iar.approvalStatus = 102,
                    iar.isClaimed = false,
                    iar.calimedDate = NULL,
                    iar.approvalDate = NULL,
                    iar.reason = NULL,
                    iar.otherReason = NULL,
                    iar.verifiedByUserId = NULL,
                    iar.verifiedByUserName = NULL,
                    iar.updatedDate = :updatedDate,
                    iar.updatedBy = :updatedBy
                WHERE iar.approvalStatus = 103
                  AND iar.isClaimed = true
                  AND iar.endDate < :currentMonthStart
            """)
    int resetRejectedIncentivesForNewMonth(
            @Param("currentMonthStart") Timestamp currentMonthStart,
            @Param("updatedDate") Timestamp updatedDate,
            @Param("updatedBy") String updatedBy
    );

    @Query("SELECT r FROM IncentiveActivityRecord r " +
            "WHERE r.ashaId = :ashaId " +
            "AND r.approvalStatus = :status")
    List<IncentiveActivityRecord> findApprovedForMonth(
            @Param("ashaId") Integer ashaId,
            @Param("status") Integer status);
}


