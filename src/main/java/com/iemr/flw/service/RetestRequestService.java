package com.iemr.flw.service;

import com.iemr.flw.dto.PendingRetestDto;
import com.iemr.flw.dto.RetestListRequestDto;
import com.iemr.flw.dto.RetestListResponseDto;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Retest requests from the Clinical Specialist doctor (TBMJA-API on central), as down-synced to this camp.
 *
 * A request is listed while it is REQUESTED, not deleted, and no result has been submitted for it on the camp
 * (/diagnostic/order/manualResult for its beneficiary and test, recorded in t_clinical_assessment_retest_action).
 * Placing an order through /diagnostic/order/push does not drop it. The request row itself is never written on
 * the camp (central owns it); a status change from central (ORDERED, DONE, CANCELLED) arrives by down-sync.
 */
@Service
public class RetestRequestService {

    private static final String COLUMNS =
            "COALESCE(r.CentralID, r.RetestRequestID), r.TestType, r.Reason, r.RequestedAt, "
            + "       COALESCE(c.BeneficiaryID, m.BeneficiaryID), r.BenRegID, "
            + "       d.FirstName, d.LastName, d.Gender, d.DOB, ct.PreferredPhoneNum, "
            + "       ad.CurrVillageId, ad.CurrVillage, "
            + "       a.DoctorName, a.SpecialistType, a.Outcome, a.AssessmentDate ";

    private static final String SELECT_COLUMNS = "SELECT " + COLUMNS;

    // The case is joined deleted or not: a retest of a deleted case is not pending (PENDING), but the
    // changes feed must still find it (SYNC_CHANGED_KEYS_SQL) to send its delete.
    private static final String FROM_JOINS =
            "FROM db_iemr.t_clinical_assessment_retest_request r "
            + "JOIN db_iemr.t_clinical_assessment_case c ON c.CaseID = r.CaseID "
            + "LEFT JOIN db_iemr.t_clinical_assessment a ON a.AssessmentID = r.AssessmentID "
            + "LEFT JOIN db_identity.m_beneficiaryregidmapping m ON m.BenRegId = r.BenRegID "
            + "LEFT JOIN db_identity.i_beneficiarymapping bm ON bm.BenMapId = ("
            + "       SELECT MAX(bm2.BenMapId) FROM db_identity.i_beneficiarymapping bm2 "
            + "       WHERE bm2.BenRegId = r.BenRegID AND (bm2.Deleted IS NULL OR bm2.Deleted = false)) "
            + "LEFT JOIN db_identity.i_beneficiarydetails d ON d.BeneficiaryDetailsId = bm.BenDetailsId "
            + "LEFT JOIN db_identity.i_beneficiarycontacts ct ON ct.BenContactsID = bm.BenContactsId "
            + "LEFT JOIN db_identity.i_beneficiaryaddress ad ON ad.BenAddressID = bm.BenAddressId "
            + "LEFT JOIN db_iemr.m_van v ON v.VanID = r.VanID ";

    // The case's service line; when the case has none, the service line of the van that raised it.
    private static final String PSM_OF_REQUEST = "COALESCE(c.ProviderServiceMapID, v.ProviderServiceMapID)";

    /** The retest's ID on central (the camp copy's CentralID): the retestRequestId the app knows. */
    private static final String RETEST_ID = "COALESCE(r.CentralID, r.RetestRequestID)";

    /** Camp-only record of a user acting on the retest (t_clinical_assessment_retest_action, alias ra). */
    private static final String ACTION_OF_REQUEST =
            "SELECT 1 FROM db_iemr.t_clinical_assessment_retest_action ra "
            + "WHERE ra.RetestRequestID = " + RETEST_ID + " ";

    /**
     * The request still needs the test: open, its case not deleted, and not yet submitted on the camp
     * (manualResult for its beneficiary and test). Placing an order (/order/push, when the user picks the
     * card) does not take it off the list; only submitting the result does.
     */
    private static final String PENDING =
            "r.Status = 'REQUESTED' AND r.Deleted = false AND c.Deleted = false "
            + "AND NOT EXISTS (" + ACTION_OF_REQUEST + ") ";

    private static final String FROM_WHERE = FROM_JOINS
            + "WHERE " + PENDING
            + "  AND (:vanId IS NULL OR r.VanID = :vanId) "
            + "  AND (:providerServiceMapId IS NULL OR " + PSM_OF_REQUEST + " = :providerServiceMapId) "
            + "  AND (:villageId IS NULL OR ad.CurrVillageId = :villageId) ";

    // ── For the STOP-TB changes feed (type "cxrAssessment"). The key is the camp row's RetestRequestID. ──

    /** In a sync scope: the request's service line and the beneficiary's current village. */
    private static final String SYNC_SCOPE =
            PSM_OF_REQUEST + " = :psm AND ad.CurrVillageId IN (:villages) ";

    /** Keys of the pending retests in scope, keyset-paged. Parameters: :psm, :villages, :after, :limit. */
    public static final String SYNC_SNAPSHOT_KEY_SQL = "SELECT r.RetestRequestID " + FROM_JOINS
            + "WHERE " + PENDING + "AND " + SYNC_SCOPE
            + "AND r.RetestRequestID > :after ORDER BY r.RetestRequestID LIMIT :limit";

    /** Keys of the pending retests of beneficiaries that just came into scope. Parameters: :regIds, :psm. */
    public static final String SYNC_KEYS_FOR_BENEFICIARIES_SQL = "SELECT r.RetestRequestID " + FROM_JOINS
            + "WHERE " + PENDING + "AND " + PSM_OF_REQUEST + " = :psm AND r.BenRegID IN (:regIds)";

    /**
     * Requests in scope that may have joined or left the list since :since: the request row changed
     * (arrived, cancelled, deleted, status moved on), its case changed (e.g. was deleted, which drops all
     * its retests) or it was submitted on the camp. Any status, so ones that are no longer pending are
     * found too.
     */
    private static final String SYNC_CHANGED_KEYS_SQL = "SELECT r.RetestRequestID " + FROM_JOINS
            + "WHERE " + SYNC_SCOPE
            + "AND (r.LastModDate >= :since OR r.CreatedDate >= :since OR c.LastModDate >= :since "
            + "  OR EXISTS (" + ACTION_OF_REQUEST + " AND ra.ActedAt >= :since)) "
            + "AND r.RetestRequestID > :after ORDER BY r.RetestRequestID LIMIT :limit";

    /**
     * Pending retests of a beneficiary for one test, to mark when a result is submitted for it. Only rows
     * already on the camp when the result was saved (RetestRequestID up to :upToKey, read before the
     * save): a request down-synced while the result was being saved is for a later test and stays listed.
     * Parameters: :beneficiaryId, :testType, :upToKey. Returns camp RetestRequestID, central ID, BeneficiaryID.
     */
    private static final String UNMARKED_FOR_BENEFICIARY_TEST_SQL =
            "SELECT r.RetestRequestID, " + RETEST_ID + ", COALESCE(c.BeneficiaryID, m.BeneficiaryID) "
            + FROM_JOINS
            + "WHERE " + PENDING
            + "  AND COALESCE(c.BeneficiaryID, m.BeneficiaryID) = :beneficiaryId "
            + "  AND r.TestType = :testType "
            + "  AND r.RetestRequestID <= :upToKey";

    private static final String LATEST_KEY_SQL =
            "SELECT COALESCE(MAX(RetestRequestID), 0) FROM db_iemr.t_clinical_assessment_retest_request";

    private static final String INSERT_ACTION_SQL =
            "INSERT IGNORE INTO db_iemr.t_clinical_assessment_retest_action "
            + "(RetestRequestID, CampRetestRequestID, BeneficiaryID, TestType, Action, ActedBy, ActedAt) "
            + "VALUES (:retestRequestId, :campRetestRequestId, :beneficiaryId, :testType, :action, :actedBy, :actedAt)";

    /** Action recorded when a result is submitted for the retest's test (manualResult). */
    public static final String ACTION_SUBMITTED = "SUBMITTED";

    private static final String SYNC_ROWS_SQL = "SELECT r.RetestRequestID, " + COLUMNS + FROM_JOINS
            + "WHERE " + PENDING + "AND r.RetestRequestID IN (:ids)";

    private static final String PAGE_SQL = SELECT_COLUMNS + FROM_WHERE
            + "ORDER BY r.RequestedAt, r.RetestRequestID LIMIT :limit OFFSET :offset";

    private static final String COUNT_SQL = "SELECT COUNT(*) " + FROM_WHERE;

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    @PersistenceContext(unitName = "db_iemr")
    private EntityManager em;

    /**
     * One page of pending retests, oldest request first. At least one of vanId, providerServiceMapId or
     * villageId is required, e.g. providerServiceMapId + villageId lists the whole village whatever van raised
     * the request. limit is the page size; offset (records to skip) is used when sent, else it is
     * pageNo * limit, pageNo starting at 0.
     */
    @Transactional(readOnly = true)
    public RetestListResponseDto getRetestList(RetestListRequestDto request) {
        if (request == null || (request.getVanId() == null && request.getProviderServiceMapId() == null
                && request.getVillageId() == null))
            throw new IllegalArgumentException("At least one of vanId, providerServiceMapId or villageId is required");
        int limit = request.getLimit() == null ? DEFAULT_LIMIT : request.getLimit();
        if (limit < 1 || limit > MAX_LIMIT)
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        long offset;
        if (request.getOffset() != null) {
            if (request.getOffset() < 0)
                throw new IllegalArgumentException("offset must be 0 or more");
            offset = request.getOffset();
        } else {
            int pageNo = request.getPageNo() == null ? 0 : request.getPageNo();
            if (pageNo < 0)
                throw new IllegalArgumentException("pageNo must be 0 or more");
            offset = (long) pageNo * limit;
        }

        long total = ((Number) withFilters(em.createNativeQuery(COUNT_SQL), request).getSingleResult()).longValue();
        List<PendingRetestDto> retests = total == 0 || offset >= total ? new ArrayList<>()
                : toDtos(withFilters(em.createNativeQuery(PAGE_SQL), request)
                        .setParameter("limit", limit)
                        .setParameter("offset", offset)
                        .getResultList());
        int totalPages = (int) ((total + limit - 1) / limit);
        return new RetestListResponseDto((int) (offset / limit), limit, offset, total, totalPages, retests);
    }

    private static Query withFilters(Query query, RetestListRequestDto request) {
        return query.setParameter("vanId", request.getVanId())
                .setParameter("providerServiceMapId", request.getProviderServiceMapId())
                .setParameter("villageId", request.getVillageId());
    }

    /**
     * Keys (RetestRequestID) of requests in the sync scope that changed, or whose test was ordered or
     * changed status, at or after sinceEpochSeconds. Some may no longer be pending; see pendingByIds.
     * Keyset-paged: at most limit keys above afterKey, in key order.
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public List<Long> changedKeysSince(Integer psm, List<Integer> villages, long sinceEpochSeconds, long afterKey,
                                       int limit) {
        List<Object> rows = em.createNativeQuery(SYNC_CHANGED_KEYS_SQL)
                .setParameter("psm", psm)
                .setParameter("villages", villages)
                .setParameter("since", new Timestamp(sinceEpochSeconds * 1000))
                .setParameter("after", afterKey)
                .setParameter("limit", limit)
                .getResultList();
        List<Long> keys = new ArrayList<>(rows.size());
        for (Object r : rows) keys.add(((Number) r).longValue());
        return keys;
    }

    /**
     * The getRetestList row of each of these requests (by RetestRequestID) that is still pending;
     * requests no longer pending are absent from the map.
     */
    @Transactional(readOnly = true)
    public Map<Long, PendingRetestDto> pendingByIds(List<Long> ids) {
        Map<Long, PendingRetestDto> out = new LinkedHashMap<>();
        if (ids == null || ids.isEmpty()) return out;
        List<?> rows = em.createNativeQuery(SYNC_ROWS_SQL).setParameter("ids", ids).getResultList();
        List<PendingRetestDto> dtos = toDtos(rows, 1);
        for (int i = 0; i < rows.size(); i++) {
            out.put(toLong(((Object[]) rows.get(i))[0]), dtos.get(i));
        }
        return out;
    }

    /**
     * The highest camp RetestRequestID now. Read before a result is saved and passed to markSubmitted, so
     * only requests already on the camp then are marked: the down-sync that writes requests does not take
     * the beneficiary lock, and a request it inserts later gets a higher ID.
     */
    @Transactional(readOnly = true)
    public long latestRequestKey() {
        return ((Number) em.createNativeQuery(LATEST_KEY_SQL).getSingleResult()).longValue();
    }

    /**
     * Marks the beneficiary's pending retests of the test behind orderType (RetestRequestID up to upToKey,
     * from latestRequestKey) as submitted on the camp, so they leave the retest list and the changes feed
     * sends them as deletes. Called when a result is submitted (manualResult). An orderType that is not a
     * retest test (e.g. MDR_RIF), or a beneficiary with no pending retest of it, marks nothing. All or
     * nothing: a failure marks none, and calling again marks them. Returns the central IDs (retestRequestId) marked.
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public List<Long> markSubmitted(Long beneficiaryId, String orderType, String actedBy, long upToKey) {
        String testType = testTypeFor(orderType);
        List<Long> marked = new ArrayList<>();
        if (beneficiaryId == null || testType == null) return marked;
        List<Object[]> rows = em.createNativeQuery(UNMARKED_FOR_BENEFICIARY_TEST_SQL)
                .setParameter("beneficiaryId", beneficiaryId)
                .setParameter("testType", testType)
                .setParameter("upToKey", upToKey)
                .getResultList();
        // Same clock as the feed's :since (the application's), not the database server's.
        Timestamp now = new Timestamp(System.currentTimeMillis());
        for (Object[] row : rows) {
            Long retestRequestId = toLong(row[1]);
            em.createNativeQuery(INSERT_ACTION_SQL)
                    .setParameter("actedAt", now)
                    .setParameter("retestRequestId", retestRequestId)
                    .setParameter("campRetestRequestId", toLong(row[0]))
                    .setParameter("beneficiaryId", toLong(row[2]))
                    .setParameter("testType", testType)
                    .setParameter("action", ACTION_SUBMITTED)
                    .setParameter("actedBy", actedBy)
                    .executeUpdate();
            marked.add(retestRequestId);
        }
        return marked;
    }

    /** Central ID (retestRequestId) of each camp RetestRequestID (the feed's key). */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public Map<Long, Long> retestIdsForKeys(List<Long> keys) {
        Map<Long, Long> out = new LinkedHashMap<>();
        if (keys == null || keys.isEmpty()) return out;
        List<Object[]> rows = em.createNativeQuery("SELECT r.RetestRequestID, " + RETEST_ID
                        + " FROM db_iemr.t_clinical_assessment_retest_request r WHERE r.RetestRequestID IN (:keys)")
                .setParameter("keys", keys)
                .getResultList();
        for (Object[] row : rows) out.put(toLong(row[0]), toLong(row[1]));
        return out;
    }

    /** The retest TestType an order of this type answers: XRAY_CHEST → XRAY, MTB / MTB_PLUS → NAAT. */
    private static String testTypeFor(String orderType) {
        if (orderType == null) return null;
        switch (orderType.trim().toUpperCase()) {
            case "XRAY_CHEST": return "XRAY";
            case "MTB":
            case "MTB_PLUS": return "NAAT";
            default: return null;
        }
    }

    private static List<PendingRetestDto> toDtos(List<?> rows) {
        return toDtos(rows, 0);
    }

    /** first: index of the first getRetestList column in each row. */
    private static List<PendingRetestDto> toDtos(List<?> rows, int first) {
        List<PendingRetestDto> result = new ArrayList<>();
        for (Object rowObj : rows) {
            Object[] all = (Object[]) rowObj;
            Object[] row = first == 0 ? all : Arrays.copyOfRange(all, first, all.length);
            PendingRetestDto dto = new PendingRetestDto();
            dto.setRetestRequestId(toLong(row[0]));
            dto.setTestType(toStr(row[1]));
            dto.setOrderType(orderTypeFor(dto.getTestType()));
            dto.setReason(toStr(row[2]));
            dto.setRequestedAt(toTimestamp(row[3]));
            dto.setBeneficiaryId(toLong(row[4]));
            dto.setBenRegId(toLong(row[5]));
            dto.setFirstName(toStr(row[6]));
            dto.setLastName(toStr(row[7]));
            dto.setGender(toStr(row[8]));
            dto.setDob(toTimestamp(row[9]));
            dto.setPhoneNo(toStr(row[10]));
            dto.setVillageId(row[11] != null ? ((Number) row[11]).intValue() : null);
            dto.setVillageName(toStr(row[12]));
            dto.setDoctorName(toStr(row[13]));
            dto.setSpecialistType(toStr(row[14]));
            dto.setAssessmentOutcome(toStr(row[15]));
            dto.setAssessmentDate(toSqlDate(row[16]));
            result.add(dto);
        }
        return result;
    }

    /** The order type the app passes to /diagnostic/order/push for this retest. */
    private static String orderTypeFor(String testType) {
        if ("XRAY".equalsIgnoreCase(testType))
            return "XRAY_CHEST";
        if ("NAAT".equalsIgnoreCase(testType))
            return "MTB";
        return null;
    }

    private static String toStr(Object o) {
        return o != null ? o.toString() : null;
    }

    private static Long toLong(Object o) {
        return o != null ? ((Number) o).longValue() : null;
    }

    private static Timestamp toTimestamp(Object o) {
        if (o == null)
            return null;
        if (o instanceof Timestamp t)
            return t;
        if (o instanceof LocalDateTime ldt)
            return Timestamp.valueOf(ldt);
        if (o instanceof java.util.Date d)
            return new Timestamp(d.getTime());
        return null;
    }

    private static java.sql.Date toSqlDate(Object o) {
        if (o == null)
            return null;
        if (o instanceof java.sql.Date d)
            return d;
        if (o instanceof LocalDate ld)
            return java.sql.Date.valueOf(ld);
        if (o instanceof java.util.Date d)
            return new java.sql.Date(d.getTime());
        return null;
    }
}
