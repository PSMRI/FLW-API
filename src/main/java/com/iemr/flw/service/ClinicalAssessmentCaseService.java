package com.iemr.flw.service;

import com.iemr.flw.dto.AssessedCaseDto;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Clinical Specialist cases as down-synced to this camp, limited to those the doctor has assessed: at least one
 * submitted assessment in which the doctor marked something. Cases with nothing marked are left out. Drafts never reach the camp; IsDraft is still checked so
 * the API gives the same answer on a DB that also holds central's drafts.
 */
@Service
public class ClinicalAssessmentCaseService {

    /** The doctor marked something in the assessment: an outcome, any advice, the CXR review or notes. */
    private static final String MARKED =
            "(a.Outcome IS NOT NULL OR a.AdviceNaat = true OR a.AdviceRepeatCxr = true "
            + " OR a.AdviceReferHigherCentre = true OR a.AdviceOtherInvestigations = true "
            + " OR a.CxrQualityAdequate IS NOT NULL OR NULLIF(TRIM(a.CxrInterpretation), '') IS NOT NULL "
            + " OR NULLIF(TRIM(a.ClinicalNotes), '') IS NOT NULL OR NULLIF(TRIM(a.OtherInvestigationDetails), '') IS NOT NULL)";

    private static final String CASE_COLUMNS =
            "c.CaseID, COALESCE(c.CentralID, c.CaseID), "
            + "       COALESCE(c.BeneficiaryID, m.BeneficiaryID), c.BenRegID, "
            + "       d.FirstName, d.LastName, d.Gender, d.DOB, ct.PreferredPhoneNum, "
            + "       ad.CurrVillageId, ad.CurrVillage, "
            + "       c.VanID, c.ProviderServiceMapID, c.Status, c.Outcome, "
            + "       c.ReasonAbnormalCxr, c.ReasonNoCxrHighRisk, c.ReasonChild, c.XrayState, c.NaatState, "
            + "       c.Symptomatic, c.DateListed, c.CompletedDate, c.NewEvidenceAt ";

    private static final String CASE_FROM =
            "FROM db_iemr.t_clinical_assessment_case c "
            + "LEFT JOIN db_identity.m_beneficiaryregidmapping m ON m.BenRegId = c.BenRegID "
            + "LEFT JOIN db_identity.i_beneficiarymapping bm ON bm.BenMapId = ("
            + "       SELECT MAX(bm2.BenMapId) FROM db_identity.i_beneficiarymapping bm2 "
            + "       WHERE bm2.BenRegId = c.BenRegID AND (bm2.Deleted IS NULL OR bm2.Deleted = false)) "
            + "LEFT JOIN db_identity.i_beneficiarydetails d ON d.BeneficiaryDetailsId = bm.BenDetailsId "
            + "LEFT JOIN db_identity.i_beneficiarycontacts ct ON ct.BenContactsID = bm.BenContactsId "
            + "LEFT JOIN db_identity.i_beneficiaryaddress ad ON ad.BenAddressID = bm.BenAddressId ";

    /** Not deleted, with at least one submitted assessment in which the doctor marked something. */
    private static final String ASSESSED =
            "c.Deleted = false "
            + "AND EXISTS (SELECT 1 FROM db_iemr.t_clinical_assessment a "
            + "            WHERE a.CaseID = c.CaseID AND a.IsDraft = false AND a.Deleted = false AND " + MARKED + ") ";

    private static final String CASES_SQL = "SELECT " + CASE_COLUMNS + CASE_FROM
            + "WHERE " + ASSESSED
            + "  AND (:vanId IS NULL OR c.VanID = :vanId) "
            + "  AND (:providerServiceMapId IS NULL OR c.ProviderServiceMapID = :providerServiceMapId) "
            + "  AND (:villageId IS NULL OR ad.CurrVillageId = :villageId) "
            + "  AND (:beneficiaryId IS NULL OR COALESCE(c.BeneficiaryID, m.BeneficiaryID) = :beneficiaryId) "
            + "ORDER BY COALESCE(c.CompletedDate, c.DateListed) DESC, c.CaseID DESC";

    // ── For the STOP-TB changes feed (type "clinicalAssessment"). A record is just a beneficiary ID: the key
    //    and the data are the public BeneficiaryID of a beneficiary with a case in t_clinical_assessment_case,
    //    whether or not the doctor has assessed it yet (unlike getAssessedCases). ──

    /** Every case in the table that is not soft-deleted: any status, assessed or not. */
    private static final String IN_TABLE = "c.Deleted = false ";

    private static final String BEN_ID = "COALESCE(c.BeneficiaryID, m.BeneficiaryID)";

    /** In a sync scope: the case's service line (else its van's) and the beneficiary's current village. */
    private static final String PSM_OF_CASE =
            "COALESCE(c.ProviderServiceMapID, (SELECT v.ProviderServiceMapID FROM db_iemr.m_van v WHERE v.VanID = c.VanID))";

    private static final String SYNC_SCOPE = PSM_OF_CASE + " = :psm AND ad.CurrVillageId IN (:villages) ";

    /** Beneficiary IDs with a case in scope, keyset-paged. Parameters: :psm, :villages, :after, :limit. */
    public static final String SYNC_SNAPSHOT_KEY_SQL = "SELECT DISTINCT " + BEN_ID + " AS ben " + CASE_FROM
            + "WHERE " + IN_TABLE + "AND " + SYNC_SCOPE
            + "AND " + BEN_ID + " > :after ORDER BY ben LIMIT :limit";

    /** Beneficiary IDs with a case, of beneficiaries that just came into scope. Parameters: :regIds, :psm. */
    public static final String SYNC_KEYS_FOR_BENEFICIARIES_SQL = "SELECT DISTINCT " + BEN_ID + " " + CASE_FROM
            + "WHERE " + IN_TABLE + "AND " + PSM_OF_CASE + " = :psm AND c.BenRegID IN (:regIds) "
            + "AND " + BEN_ID + " IS NOT NULL";

    /**
     * Beneficiaries in scope with a case whose case row, any assessment or any retest request changed at
     * or after :since, deleted or not, so beneficiaries that are no longer listed are found too.
     */
    private static final String SYNC_CHANGED_KEYS_SQL = "SELECT DISTINCT " + BEN_ID + " AS ben " + CASE_FROM
            + "WHERE " + SYNC_SCOPE + "AND " + BEN_ID + " IS NOT NULL "
            + "AND (c.LastModDate >= :since OR c.CreatedDate >= :since "
            + "  OR EXISTS (SELECT 1 FROM db_iemr.t_clinical_assessment a WHERE a.CaseID = c.CaseID "
            + "             AND (a.LastModDate >= :since OR a.CreatedDate >= :since)) "
            + "  OR EXISTS (SELECT 1 FROM db_iemr.t_clinical_assessment_retest_request r WHERE r.CaseID = c.CaseID "
            + "             AND (r.LastModDate >= :since OR r.CreatedDate >= :since))) "
            + "AND " + BEN_ID + " > :after ORDER BY ben LIMIT :limit";

    /**
     * Which of these beneficiary IDs still have a (not deleted) case in the sync scope (the snapshot's scope),
     * so a case of another service line or village never keeps a beneficiary listed here.
     * Parameters: :ids, :psm, :villages.
     */
    private static final String SYNC_ASSESSED_BENS_SQL = "SELECT DISTINCT " + BEN_ID + " " + CASE_FROM
            + "WHERE " + IN_TABLE + "AND " + SYNC_SCOPE
            + "AND (c.BeneficiaryID IN (:ids) OR m.BeneficiaryID IN (:ids))";

    @PersistenceContext(unitName = "db_iemr")
    private EntityManager em;

    /**
     * Beneficiary IDs of the assessed cases, newest assessed first; a beneficiary with several assessed
     * cases appears once.
     */
    @Transactional(readOnly = true)
    public List<Long> getAssessedCases(Integer vanId, Integer providerServiceMapId, Integer villageId,
            Long beneficiaryId) {
        List<?> caseRows = em.createNativeQuery(CASES_SQL)
                .setParameter("vanId", vanId)
                .setParameter("providerServiceMapId", providerServiceMapId)
                .setParameter("villageId", villageId)
                .setParameter("beneficiaryId", beneficiaryId)
                .getResultList();
        Set<Long> ids = new LinkedHashSet<>();
        for (AssessedCaseDto c : toCases(caseRows).values()) {
            if (c.getBeneficiaryId() != null) ids.add(c.getBeneficiaryId());
        }
        return new ArrayList<>(ids);
    }

    /**
     * Beneficiary IDs in the sync scope whose cases, assessments or retest requests changed at or after
     * sinceEpochSeconds. Some may no longer be listed; see assessedBeneficiaryIds.
     * Keyset-paged: at most limit IDs above afterKey, in ID order.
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
        for (Object r : rows) if (r != null) keys.add(((Number) r).longValue());
        return keys;
    }

    /**
     * Those of these beneficiary IDs that still have a case (not deleted, assessed or not) inside
     * the sync scope: the case's service line psm and the beneficiary's current village in villages.
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public Set<Long> assessedBeneficiaryIds(Integer psm, List<Integer> villages, List<Long> ids) {
        Set<Long> out = new LinkedHashSet<>();
        if (ids == null || ids.isEmpty()) return out;
        List<Object> rows = em.createNativeQuery(SYNC_ASSESSED_BENS_SQL)
                .setParameter("ids", ids)
                .setParameter("psm", psm)
                .setParameter("villages", villages)
                .getResultList();
        for (Object r : rows) {
            if (r != null && ids.contains(((Number) r).longValue())) out.add(((Number) r).longValue());
        }
        return out;
    }

    /** Case rows (CASE_COLUMNS) to records, keyed by local CaseID. */
    private Map<Long, AssessedCaseDto> toCases(List<?> caseRows) {
        if (caseRows.isEmpty())
            return new LinkedHashMap<>();

        // keyed by the local IDs, which the child rows reference on this DB
        Map<Long, AssessedCaseDto> cases = new LinkedHashMap<>();
        for (Object rowObj : caseRows) {
            Object[] r = (Object[]) rowObj;
            AssessedCaseDto c = new AssessedCaseDto();
            c.setCaseId(toLong(r[1]));
            c.setBeneficiaryId(toLong(r[2]));
            c.setBenRegId(toLong(r[3]));
            c.setFirstName(toStr(r[4]));
            c.setLastName(toStr(r[5]));
            c.setGender(toStr(r[6]));
            c.setDob(toTimestamp(r[7]));
            c.setPhoneNo(toStr(r[8]));
            c.setVillageId(toInt(r[9]));
            c.setVillageName(toStr(r[10]));
            c.setVanId(toInt(r[11]));
            c.setProviderServiceMapId(toInt(r[12]));
            c.setStatus(toStr(r[13]));
            c.setOutcome(toStr(r[14]));
            c.setReasonAbnormalCxr(toBool(r[15]));
            c.setReasonNoCxrHighRisk(toBool(r[16]));
            c.setReasonChild(toBool(r[17]));
            c.setXrayState(toStr(r[18]));
            c.setNaatState(toStr(r[19]));
            c.setSymptomatic(toBool(r[20]));
            c.setDateListed(toTimestamp(r[21]));
            c.setCompletedDate(toTimestamp(r[22]));
            c.setNewEvidenceAt(toTimestamp(r[23]));
            cases.put(toLong(r[0]), c);
        }

        return cases;
    }

    private static String toStr(Object o) {
        return o != null ? o.toString() : null;
    }

    private static Long toLong(Object o) {
        return o != null ? ((Number) o).longValue() : null;
    }

    private static Integer toInt(Object o) {
        return o != null ? ((Number) o).intValue() : null;
    }

    /** BIT(1) comes back as Boolean, or as a number / byte[] depending on the driver settings. */
    private static Boolean toBool(Object o) {
        if (o == null)
            return null;
        if (o instanceof Boolean b)
            return b;
        if (o instanceof Number n)
            return n.intValue() != 0;
        if (o instanceof byte[] bytes)
            return bytes.length > 0 && bytes[0] != 0;
        return Boolean.parseBoolean(o.toString());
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
}
