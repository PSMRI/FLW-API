package com.iemr.flw.repo.iemr;

import com.iemr.flw.domain.iemr.DiagnosticOrder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface DiagnosticOrderRepo extends JpaRepository<DiagnosticOrder, Long> {

    // A newer (non-deleted, any status) order of one of these types exists for the beneficiary: an older order
    // is then superseded, and its late corrections must not touch the beneficiary's current referral.
    boolean existsByBeneficiaryIdAndOrderTypeInAndDeletedFalseAndCreatedDateAfter(Long beneficiaryId,
            Collection<String> orderTypes, Timestamp createdDate);

    Optional<DiagnosticOrder> findByExternalOrderId(String externalOrderId);

    Optional<DiagnosticOrder> findFirstByBeneficiaryIdAndVisitCodeAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(
            Long beneficiaryId, Long visitCode, String orderType);

    Optional<DiagnosticOrder> findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(
            Long beneficiaryId, String orderType);

    @Query("SELECT o FROM DiagnosticOrder o WHERE o.beneficiaryId = :beneficiaryId AND o.deleted = false ORDER BY o.createdDate DESC")
    List<DiagnosticOrder> findByBeneficiaryId(@Param("beneficiaryId") Long beneficiaryId);

    @Query("SELECT o FROM DiagnosticOrder o WHERE o.orderType = 'XRAY_CHEST' " +
            "AND o.status IN ('PENDING', 'IN_PROGRESS') " +
            "AND o.deleted = false " +
            "ORDER BY o.lastPolledAt ASC NULLS FIRST")
    List<DiagnosticOrder> findXrayDueForPoll();

    @Query("SELECT o FROM DiagnosticOrder o WHERE o.orderType IN ('MTB', 'MTB_PLUS', 'MDR_RIF') " +
            "AND o.status IN ('PENDING', 'IN_PROGRESS', 'INVALID') " +
            "AND o.deleted = false " +
            "ORDER BY o.lastPolledAt ASC NULLS FIRST")
    List<DiagnosticOrder> findTrueNatDueForPoll();

    // The (disabled) daily close only touches orders created within [dayStart, dayEnd) — i.e. today's.
    @Query("SELECT o FROM DiagnosticOrder o WHERE o.status IN ('PENDING', 'IN_PROGRESS', 'INVALID') AND o.deleted = false " +
            "AND o.createdDate >= :dayStart AND o.createdDate < :dayEnd")
    List<DiagnosticOrder> findAllOutstandingOrders(@Param("dayStart") Timestamp dayStart, @Param("dayEnd") Timestamp dayEnd);

    // COMPLETED orders the vendor accepted (providerOrderId is set only on a successful push) whose
    // documents still need fetching: no stored document at all, or an MTB/MTB_PLUS order whose MTB
    // result is TB Positive but has no MDR RIF report yet (the vendor adds the RIF test, and its
    // report, after a positive MTB). Mostly orders whose result was entered manually, which the poll
    // no longer visits. Excludes orders the vendor never received: no-vendor orders and failed pushes.
    @Query("SELECT o FROM DiagnosticOrder o WHERE o.deleted = false " +
            "AND o.externalOrderId IS NOT NULL AND o.providerOrderId IS NOT NULL " +
            "AND o.status = 'COMPLETED' " +
            "AND (NOT EXISTS (SELECT d.id FROM DiagnosticDocument d " +
            "        WHERE d.externalOrderId = o.externalOrderId AND d.deleted = false) " +
            "  OR (o.orderType IN ('MTB', 'MTB_PLUS') " +
            "      AND EXISTS (SELECT r.id FROM DiagnosticResult r WHERE r.externalOrderId = o.externalOrderId " +
            "          AND r.deleted = false AND r.resultType IN ('MTB', 'MTB_PLUS') AND r.resultSummary = 'TB Positive') " +
            "      AND NOT EXISTS (SELECT d.id FROM DiagnosticDocument d WHERE d.externalOrderId = o.externalOrderId " +
            "          AND d.deleted = false AND d.documentType = 'MDR_RIF_REPORT'))) " +
            "ORDER BY o.createdDate ASC")
    List<DiagnosticOrder> findOrdersNeedingDocuments();

    @Transactional
    @Modifying
    @Query("UPDATE DiagnosticOrder o SET o.vanSerialNo = o.id WHERE o.id = :id")
    void updateVanSerialNo(@Param("id") Long id);

    // Saves the order and sets vanSerialNo = id in ONE transaction: save() and updateVanSerialNo() both
    // join this transaction (REQUIRED propagation), so the row is committed with vanSerialNo already set.
    // Why: the service has no outer transaction (vendor HTTP calls must not hold one open), so a plain
    // save() committed the row on its own with vanSerialNo NULL, and van sync could pick it up before
    // the separate stamp ran — or never got stamped if the app died in between.
    // Use this for every insert. Later saves can't clear vanSerialNo: the column is updatable = false.
    @Transactional
    default DiagnosticOrder saveWithVanSerialNo(DiagnosticOrder order) {
        DiagnosticOrder saved = save(order);
        if (saved.getVanSerialNo() == null) {
            updateVanSerialNo(saved.getId());
            saved.setVanSerialNo(saved.getId()); // bulk UPDATE doesn't touch the in-memory entity
        }
        return saved;
    }

    // A poll that changed nothing only records when it ran (and the retry count), leaving processed,
    // modified_by and the rest of the row alone: no re-upload to central, no change-log line.
    @Transactional
    @Modifying
    @Query("UPDATE DiagnosticOrder o SET o.lastPolledAt = :polledAt, o.retryCount = :retryCount WHERE o.id = :id")
    int recordUnchangedPoll(@Param("id") Long id, @Param("polledAt") Timestamp polledAt,
                            @Param("retryCount") Integer retryCount);

    // Beneficiary-status-summary queries, filtered the same way as
    // FormResponseRepo.findBeneficiaryIdsByFormIdAndStatusFiltered - null-safe optional
    // villageId/providerServiceMapId via a correlated BenFlowStatus subquery.
    // Each also requires o.id to be the latest (max id) order for its beneficiaryId+orderType, so a
    // beneficiary with an old terminal order and a new in-flight retest of the same orderType
    // is bucketed only by the retest, not both.
    @Query("SELECT o.beneficiaryId FROM DiagnosticOrder o WHERE o.orderType = :orderType AND o.deleted = false " +
            "AND o.status IN ('PENDING', 'IN_PROGRESS') " +
            "AND o.id = (SELECT MAX(o2.id) FROM DiagnosticOrder o2 " +
            "WHERE o2.beneficiaryId = o.beneficiaryId AND o2.orderType = :orderType AND o2.deleted = false) " +
            "AND o.beneficiaryId IN (SELECT b.beneficiaryID FROM BenFlowStatus b WHERE b.deleted = false " +
            "AND (:villageId IS NULL OR b.villageID = :villageId) " +
            "AND (:providerServiceMapId IS NULL OR b.providerServiceMapId = :providerServiceMapId))")
    List<Long> findBeneficiaryIdsAwaitingProviderResult(@Param("orderType") String orderType,
            @Param("villageId") Integer villageId, @Param("providerServiceMapId") Integer providerServiceMapId);

    @Query("SELECT o.beneficiaryId FROM DiagnosticOrder o WHERE o.orderType = :orderType AND o.deleted = false " +
            "AND o.status = 'COMPLETED' " +
            "AND o.id = (SELECT MAX(o2.id) FROM DiagnosticOrder o2 " +
            "WHERE o2.beneficiaryId = o.beneficiaryId AND o2.orderType = :orderType AND o2.deleted = false) " +
            "AND o.beneficiaryId IN (SELECT b.beneficiaryID FROM BenFlowStatus b WHERE b.deleted = false " +
            "AND (:villageId IS NULL OR b.villageID = :villageId) " +
            "AND (:providerServiceMapId IS NULL OR b.providerServiceMapId = :providerServiceMapId))")
    List<Long> findBeneficiaryIdsCompleted(@Param("orderType") String orderType,
            @Param("villageId") Integer villageId, @Param("providerServiceMapId") Integer providerServiceMapId);

    @Query("SELECT o.beneficiaryId FROM DiagnosticOrder o WHERE o.orderType = :orderType AND o.deleted = false " +
            "AND o.status = 'FAILED' " +
            "AND o.id = (SELECT MAX(o2.id) FROM DiagnosticOrder o2 " +
            "WHERE o2.beneficiaryId = o.beneficiaryId AND o2.orderType = :orderType AND o2.deleted = false) " +
            "AND o.beneficiaryId IN (SELECT b.beneficiaryID FROM BenFlowStatus b WHERE b.deleted = false " +
            "AND (:villageId IS NULL OR b.villageID = :villageId) " +
            "AND (:providerServiceMapId IS NULL OR b.providerServiceMapId = :providerServiceMapId))")
    List<Long> findBeneficiaryIdsFailed(@Param("orderType") String orderType,
            @Param("villageId") Integer villageId, @Param("providerServiceMapId") Integer providerServiceMapId);

    @Query("SELECT o.beneficiaryId FROM DiagnosticOrder o WHERE o.orderType = :orderType AND o.deleted = false " +
            "AND o.status IN ('CLOSED', 'CANCELLED', 'EXPIRED', 'REFUSED') " +
            "AND o.id = (SELECT MAX(o2.id) FROM DiagnosticOrder o2 " +
            "WHERE o2.beneficiaryId = o.beneficiaryId AND o2.orderType = :orderType AND o2.deleted = false) " +
            "AND o.beneficiaryId IN (SELECT b.beneficiaryID FROM BenFlowStatus b WHERE b.deleted = false " +
            "AND (:villageId IS NULL OR b.villageID = :villageId) " +
            "AND (:providerServiceMapId IS NULL OR b.providerServiceMapId = :providerServiceMapId))")
    List<Long> findBeneficiaryIdsClosed(@Param("orderType") String orderType,
            @Param("villageId") Integer villageId, @Param("providerServiceMapId") Integer providerServiceMapId);

    @Query("SELECT o.beneficiaryId FROM DiagnosticOrder o WHERE o.orderType = :orderType AND o.deleted = false " +
            "AND o.status = 'MANUAL_ENTRY' " +
            "AND o.id = (SELECT MAX(o2.id) FROM DiagnosticOrder o2 " +
            "WHERE o2.beneficiaryId = o.beneficiaryId AND o2.orderType = :orderType AND o2.deleted = false) " +
            "AND o.beneficiaryId IN (SELECT b.beneficiaryID FROM BenFlowStatus b WHERE b.deleted = false " +
            "AND (:villageId IS NULL OR b.villageID = :villageId) " +
            "AND (:providerServiceMapId IS NULL OR b.providerServiceMapId = :providerServiceMapId))")
    List<Long> findBeneficiaryIdsAwaitingManualEntry(@Param("orderType") String orderType,
            @Param("villageId") Integer villageId, @Param("providerServiceMapId") Integer providerServiceMapId);

    // The five queries above in one pass: beneficiaryId + status of each beneficiary's latest order,
    // same filters, for the caller to bucket by status.
    @Query("SELECT o.beneficiaryId, o.status FROM DiagnosticOrder o WHERE o.orderType = :orderType AND o.deleted = false " +
            "AND o.status IN ('PENDING', 'IN_PROGRESS', 'COMPLETED', 'FAILED', 'CLOSED', 'CANCELLED', 'EXPIRED', 'REFUSED', 'MANUAL_ENTRY', 'INVALID') " +
            "AND o.id = (SELECT MAX(o2.id) FROM DiagnosticOrder o2 " +
            "WHERE o2.beneficiaryId = o.beneficiaryId AND o2.orderType = :orderType AND o2.deleted = false) " +
            "AND o.beneficiaryId IN (SELECT b.beneficiaryID FROM BenFlowStatus b WHERE b.deleted = false " +
            "AND (:villageId IS NULL OR b.villageID = :villageId) " +
            "AND (:providerServiceMapId IS NULL OR b.providerServiceMapId = :providerServiceMapId))")
    List<Object[]> findLatestOrderStatusByBeneficiary(@Param("orderType") String orderType,
            @Param("villageId") Integer villageId, @Param("providerServiceMapId") Integer providerServiceMapId);

    // True when the beneficiary already has an order of this type that a new referral must not
    // duplicate: any row created since dayStart (whatever its status, so a FAILED push is left for
    // the nurse's Retry instead of being re-sent every sweep), or an open/resolved order from an
    // earlier day, which createAndPushOrder would return instead of creating a new one anyway.
    @Query("SELECT COUNT(o) > 0 FROM DiagnosticOrder o WHERE o.beneficiaryId = :beneficiaryId " +
            "AND o.orderType = :orderType AND o.deleted = false " +
            "AND (o.createdDate >= :dayStart OR o.status IN ('PENDING', 'IN_PROGRESS', 'COMPLETED', 'MANUAL_ENTRY', 'INVALID'))")
    boolean hasOrderTodayOrOpen(@Param("beneficiaryId") Long beneficiaryId, @Param("orderType") String orderType,
            @Param("dayStart") Timestamp dayStart);

    // True when the beneficiary has an order of this type newer than orderId (higher id: created later)
    // that already has a result of its own test. tb_suspected keeps one value per test for the
    // beneficiary, so that newer result is the one it must show, not this older order's.
    @Query("SELECT COUNT(o) > 0 FROM DiagnosticOrder o, DiagnosticResult r WHERE o.beneficiaryId = :beneficiaryId "
            + "AND o.orderType = :orderType AND o.deleted = false AND o.id > :orderId "
            + "AND r.externalOrderId = o.externalOrderId AND r.resultType = o.orderType AND r.deleted = false "
            + "AND r.resultSummary IS NOT NULL")
    boolean hasNewerOrderWithResult(@Param("beneficiaryId") Long beneficiaryId, @Param("orderType") String orderType,
            @Param("orderId") Long orderId);
}
