package com.iemr.flw.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.iemr.flw.service.BeneficiaryService;
import com.iemr.flw.service.CampConfigService;
import com.iemr.flw.service.DiagnosticOrderService;
import com.iemr.flw.dto.PendingRetestDto;
import com.iemr.flw.service.ClinicalAssessmentCaseService;
import com.iemr.flw.service.DynamicFormResponseService;
import com.iemr.flw.service.RetestRequestService;
import com.iemr.flw.service.StopTBService;
import com.iemr.flw.service.StopTBSyncService;
import com.iemr.flw.service.TBConfirmedCaseService;
import com.iemr.flw.service.TBSuspectedService;
import com.iemr.flw.service.sync.StopTBSyncType;
import com.iemr.flw.service.sync.SyncToken;
import com.iemr.flw.service.sync.UserSyncScope;
import com.iemr.flw.repo.iemr.UserServiceRoleRepo;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * STOP-TB changes feed. AMRIT-DB V132 / V32 install t_sync_change_log and its triggers on every
 * server; tablets call the feed on their camp hub (or UAT central when testing).
 *
 * The tablet keeps one opaque token. With none it gets a first full download in pages (snapshot);
 * after that, each call returns only the records with change-log lines after its token, in their
 * current state, plus the next token. Village scope is resolved here through i_ben_flow_outreach,
 * the same way today's getAll endpoints do.
 *
 * @author Piramal Swasthya
 */
@Service
public class StopTBSyncServiceImpl implements StopTBSyncService {

    private final Logger logger = LoggerFactory.getLogger(StopTBSyncServiceImpl.class);

    static final int DEFAULT_LIMIT = 200;
    static final int MAX_LIMIT = 500;
    /**
     * Beneficiary records are the most expensive to build, so a page carries at most this many; the
     * token resumes from the last one sent. They are now built with one query per table for the whole
     * page (WorklistPagePrefetch, health IDs read locally), so the cap was raised from 25 to cut the
     * number of pages a new tablet needs for its first download.
     */
    static final int MAX_BENEFICIARIES_PER_PAGE = 100;
    /** Margin under the oldest open transaction (see safePoint); lines younger than this wait. */
    static final int SAFE_LAG_SECONDS = 5;
    /** The hub keeps 30 days of log; a token older than this may point at cleaned-up lines. */
    static final long MAX_TOKEN_AGE_SECONDS = 29L * 24 * 3600;
    private static final long SUPPORT_CHECK_TTL_MS = 5 * 60 * 1000L;
    /** How far before the token's issue time a time-based delta looks for changes (see timeBasedChanges). */
    static final long TIME_BASED_LOOKBACK_SECONDS = 5 * 60;
    private static final String FLOW_TABLE = "db_iemr.i_ben_flow_outreach";

    // Same date formats the existing getAll endpoints use for these records.
    private final Gson stopTbGson = new GsonBuilder().serializeNulls().create();

    @PersistenceContext(unitName = "db_iemr")
    private EntityManager em;

    @Autowired
    private BeneficiaryService beneficiaryService;
    @Autowired
    private StopTBService stopTBService;
    @Autowired
    private TBSuspectedService tbSuspectedService;
    @Autowired
    private TBConfirmedCaseService tbConfirmedCaseService;
    @Autowired
    private DynamicFormResponseService dynamicFormResponseService;
    @Autowired
    private DiagnosticOrderService diagnosticOrderService;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private CampConfigService campConfigService;
    @Autowired
    private RetestRequestService retestRequestService;
    @Autowired
    private ClinicalAssessmentCaseService clinicalAssessmentCaseService;

    private static final long USER_SCOPE_TTL_MS = 5 * 60 * 1000L;
    private final Map<Integer, Map.Entry<Long, UserSyncScope>> userScopes = new java.util.concurrent.ConcurrentHashMap<>();

    @Autowired
    private UserServiceRoleRepo userServiceRoleRepo;

    private volatile boolean innodbTrxWarned;
    private volatile Boolean supported;
    private volatile long supportCheckedAt;

    @Override
    public Map<String, Object> getChanges(Integer userId, String token, Integer providerServiceMapID,
                                          List<Integer> villageIds, List<String> types, Integer limit,
                                          String authorisation) {
        if (!isSupported()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("supported", false);
            return out;
        }
        if (userId == null) throw new IllegalArgumentException("A valid JwtToken is required");
        if (providerServiceMapID == null) throw new IllegalArgumentException("providerServiceMapID is required");
        // Only the user's own service and villages; none asked for means all of them.
        List<Integer> villages = userScope(userId).resolve(providerServiceMapID, villageIds);
        int pageSize = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        String serverId = serverId();
        SyncToken parsed = SyncToken.parse(token);
        long now = System.currentTimeMillis() / 1000;
        boolean usable = parsed != null && serverId.equals(parsed.serverId())
                && (parsed.kind() == SyncToken.Kind.SNAPSHOT || now - parsed.issuedAt() <= MAX_TOKEN_AGE_SECONDS);

        Scope scope = new Scope(providerServiceMapID, villages, requestedTypes(types));
        // A token covers only the types and villages it was issued for; anything else needs a snapshot.
        usable = usable && parsed.typesMask() == scope.typesMask() && parsed.scopeHash() == scope.scopeHash();
        // now was read before anything below reads records: it is the watermark the time-based changes of
        // a new snapshot start from, and the end of the time-based window a delta page opens.
        if (!usable) {
            if (parsed != null) logger.info("Sync token {} not usable here, starting a snapshot", parsed);
            return snapshotPage(serverId,
                    SyncToken.snapshot(serverId, safePoint(), 0, 0, scope.typesMask(), scope.scopeHash(), now),
                    scope, pageSize, authorisation);
        }
        return parsed.kind() == SyncToken.Kind.SNAPSHOT
                ? snapshotPage(serverId, parsed, scope, pageSize, authorisation)
                : deltaPage(serverId, parsed, scope, pageSize, authorisation, now);
    }

    // ── Snapshot: everything in scope, type by type, keyset-paged ─────────────

    private Map<String, Object> snapshotPage(String serverId, SyncToken at, Scope scope, int pageSize,
                                             String authorisation) {
        StopTBSyncType[] types = StopTBSyncType.values();
        int typeIndex = at.typeIndex();
        long after = at.afterKey();
        List<Map<String, Object>> items = new ArrayList<>();

        while (items.size() < pageSize && typeIndex < types.length) {
            StopTBSyncType type = types[typeIndex];
            if (!scope.types.contains(type)) {
                typeIndex++;
                after = 0;
                continue;
            }
            int want = pageSize - items.size();
            if (type == StopTBSyncType.BENEFICIARY) want = Math.min(want, MAX_BENEFICIARIES_PER_PAGE);
            List<Long> keys = snapshotKeys(type, scope, after, want);
            Map<Long, String> records = build(type, keys, scope, authorisation);
            for (Long key : keys) {
                String data = records.get(key);
                if (data != null) items.add(item(type, "upsert", key, at.seq(), data));
            }
            if (keys.size() < want) {
                typeIndex++;
                after = 0;
            } else {
                after = keys.get(keys.size() - 1);
                break;
            }
        }

        boolean done = typeIndex >= types.length;
        // The first delta's time-based changes start from when the snapshot started, not when it finished:
        // a record sent on an early page and changed while later pages were read is then sent again.
        // A snapshot token issued before it carried its start time has none; it keeps the old behaviour.
        long startedAt = at.issuedAt() > 0 ? at.issuedAt() : System.currentTimeMillis() / 1000;
        SyncToken next = done
                ? SyncToken.delta(serverId, at.seq(), startedAt, scope.typesMask(), scope.scopeHash())
                : SyncToken.snapshot(serverId, at.seq(), typeIndex, after, scope.typesMask(), scope.scopeHash(),
                        at.issuedAt());
        return page(serverId, true, items, next, !done);
    }

    @SuppressWarnings("unchecked")
    private List<Long> snapshotKeys(StopTBSyncType type, Scope scope, long after, int limit) {
        List<Object> rows = em.createNativeQuery(type.snapshotKeySql())
                .setParameter("psm", scope.psm)
                .setParameter("villages", scope.villages)
                .setParameter("after", after)
                .setParameter("limit", limit)
                .getResultList();
        List<Long> keys = new ArrayList<>(rows.size());
        for (Object r : rows) keys.add(((Number) r).longValue());
        return keys;
    }

    // ── Delta: records with log lines after the token ─────────────────────────

    @SuppressWarnings("unchecked")
    private Map<String, Object> deltaPage(String serverId, SyncToken at, Scope scope, int pageSize,
                                          String authorisation, long watermark) {
        long from = at.seq();
        long safe = Math.max(safePoint(), from);
        // The opt-in types (cxrAssessment, clinicalAssessment) are not in the change log, so a beneficiary
        // entering the villages changes none of their rows. Their scope entry is read from the beneficiary's
        // 'S' lines; when beneficiary itself was not requested, only those lines are read, for that alone.
        boolean beneficiaryRequested = scope.types.contains(StopTBSyncType.BENEFICIARY);
        boolean scopeEntryOnly = !beneficiaryRequested && scope.types.stream().anyMatch(StopTBSyncType::optIn);
        // One row per record: its latest line in range, and that line's op. Deduplicates a record
        // changed many times since the token.
        List<Object[]> rows = em.createNativeQuery(
                        "SELECT l.entity, l.row_pk, l.seq, l.op, g.scoped FROM db_iemr.t_sync_change_log l JOIN ("
                                + "  SELECT c.entity, c.row_pk, MAX(c.seq) AS last_seq, MAX(c.op = 'S') AS scoped "
                                + "  FROM db_iemr.t_sync_change_log c "
                                + "  WHERE c.seq > :from AND c.seq <= :safe "
                                + "  AND (c.entity IN (:entities) OR (:scopeEntryOnly = 1 AND c.entity = :benEntity AND c.op = 'S')) AND ("
                                + "    (c.ben_reg_id IS NOT NULL AND EXISTS (SELECT 1 FROM db_iemr.i_ben_flow_outreach f "
                                + "      WHERE f.beneficiary_reg_id = c.ben_reg_id AND f.providerServiceMapID = :psm AND f.villageID IN (:villages)))"
                                + "    OR (c.beneficiary_id IS NOT NULL AND EXISTS (SELECT 1 FROM db_iemr.i_ben_flow_outreach f "
                                + "      WHERE f.beneficiary_id = c.beneficiary_id AND f.providerServiceMapID = :psm AND f.villageID IN (:villages))))"
                                + "  GROUP BY c.entity, c.row_pk ORDER BY last_seq LIMIT :limit"
                                + ") g ON l.seq = g.last_seq ORDER BY l.seq")
                .setParameter("from", from)
                .setParameter("safe", safe)
                .setParameter("entities", scope.logEntities())
                .setParameter("scopeEntryOnly", scopeEntryOnly ? 1 : 0)
                .setParameter("benEntity", StopTBSyncType.BENEFICIARY.logEntity())
                .setParameter("psm", scope.psm)
                .setParameter("villages", scope.villages)
                .setParameter("limit", pageSize)
                .getResultList();
        boolean full = rows.size() == pageSize;

        // Keep beneficiary records per page bounded: stop before the one over the cap. The token then
        // resumes from the last row kept, so nothing after it is skipped.
        int beneficiaries = 0;
        for (int i = 0; i < rows.size(); i++) {
            if (!StopTBSyncType.BENEFICIARY.logEntity().equals(rows.get(i)[0])) continue;
            if (++beneficiaries > MAX_BENEFICIARIES_PER_PAGE) {
                rows = new ArrayList<>(rows.subList(0, i));
                full = true;
                break;
            }
        }

        // Build each type's records in one batch, then emit in log order.
        Map<StopTBSyncType, List<Long>> keysByType = new EnumMap<>(StopTBSyncType.class);
        for (Object[] r : rows) {
            StopTBSyncType type = StopTBSyncType.fromLogEntity((String) r[0]);
            // A line read only for scope entry (beneficiary not requested) is never sent itself.
            if (type != null && scope.types.contains(type)) keysByType.computeIfAbsent(type, t -> new ArrayList<>()).add(((Number) r[1]).longValue());
        }
        Map<StopTBSyncType, Map<Long, String>> built = new EnumMap<>(StopTBSyncType.class);
        keysByType.forEach((type, keys) -> built.put(type, build(type, keys, scope, authorisation)));

        List<Map<String, Object>> items = new ArrayList<>();
        // Beneficiaries that came into scope (op 'S': new flow row, or a village / service change):
        // their records logged before that never passed the scope check, so send them now.
        List<Long> scopedRegIds = new ArrayList<>();
        Map<Long, Long> scopedSeq = new HashMap<>();
        for (Object[] r : rows) {
            if (StopTBSyncType.BENEFICIARY.logEntity().equals(r[0]) && r[4] != null && ((Number) r[4]).intValue() == 1) {
                long regId = ((Number) r[1]).longValue();
                scopedRegIds.add(regId);
                scopedSeq.put(regId, ((Number) r[2]).longValue());
            }
        }
        long lastSeq = from;
        for (Object[] r : rows) {
            lastSeq = ((Number) r[2]).longValue();
            StopTBSyncType type = StopTBSyncType.fromLogEntity((String) r[0]);
            if (type == null || !scope.types.contains(type)) continue;
            long key = ((Number) r[1]).longValue();
            String data = built.get(type).get(key);
            String op = r[3] == null ? "U" : r[3].toString();
            if (data != null && !"D".equals(op)) {
                items.add(item(type, "upsert", key, lastSeq, data));
            } else if ("D".equals(op) || type != StopTBSyncType.BENEFICIARY) {
                // Gone, soft-deleted or no longer a record the app keeps (e.g. an OPD visit with no
                // complaint or drug). A beneficiary that just failed to build is never deleted on the
                // tablet; only a deleted mapping removes it.
                items.add(item(type, "delete", key, lastSeq, null));
            }
        }

        if (!scopedRegIds.isEmpty()) {
            long version = scopedSeq.values().stream().mapToLong(Long::longValue).max().orElse(lastSeq);
            for (StopTBSyncType type : scope.types) {
                if (type == StopTBSyncType.BENEFICIARY) continue;
                // Beneficiary not requested: entry lines were read only for the opt-in types.
                if (!beneficiaryRequested && !type.optIn()) continue;
                List<Long> keys = keysForBeneficiaries(type, scope, scopedRegIds);
                List<Long> alreadySent = keysByType.getOrDefault(type, List.of());
                keys.removeAll(alreadySent);
                if (keys.isEmpty()) continue;
                Map<Long, String> records = build(type, keys, scope, authorisation);
                for (Long key : keys) {
                    String data = records.get(key);
                    if (data != null) items.add(item(type, "upsert", key, version, data));
                }
            }
        }

        long nextSeq = full ? lastSeq : safe;
        // The time-based changes fill what room the change-log lines left; the rest go on later pages.
        TimeBasedPage timeBased = timeBasedChanges(scope, at, watermark, pageSize - items.size(), nextSeq,
                authorisation);
        items.addAll(timeBased.items);
        SyncToken next = timeBased.done
                ? SyncToken.delta(serverId, nextSeq, timeBased.windowEnd, scope.typesMask(), scope.scopeHash())
                : SyncToken.delta(serverId, nextSeq, at.issuedAt(), scope.typesMask(), scope.scopeHash(),
                        timeBased.typeIndex, timeBased.afterKey, timeBased.windowEnd);
        // More to come until both the change log and the time-based changes are all sent.
        return page(serverId, false, items, next, full || !timeBased.done);
    }

    /** One page's share of the time-based changes, and where the next page continues them. */
    private static final class TimeBasedPage {
        final List<Map<String, Object>> items = new ArrayList<>();
        boolean done;
        int typeIndex;
        long afterKey;
        long windowEnd;
    }

    /**
     * Types outside the change log (cxrAssessment, clinicalAssessment) find their delta by time: every
     * record in scope that changed since the token was issued, less a margin for second-resolution
     * timestamps, late commits and clock skew (resending is harmless). Each is sent as an upsert while it
     * still belongs in its list, else as a delete so the tablet drops it.
     *
     * Keyset-paged, type by type, at most capacity records per page. The window's end is the watermark
     * of the page that opened it (read before any query); while it is part-way sent the token keeps its
     * issue time and the cursor, and once it is all sent the next window starts at its end. A record
     * that changes while the window is being paged is sent then if it is still ahead of the cursor, and
     * again in the next window either way.
     */
    private TimeBasedPage timeBasedChanges(Scope scope, SyncToken at, long watermark, int capacity, long version,
                                           String authorisation) {
        TimeBasedPage out = new TimeBasedPage();
        boolean resuming = at.timeBasedInProgress();
        out.windowEnd = resuming ? at.timeWindowEnd() : watermark;
        int typeIndex = resuming ? at.typeIndex() : 0;
        long after = resuming ? at.afterKey() : 0;
        long since = at.issuedAt() - TIME_BASED_LOOKBACK_SECONDS;
        int remaining = Math.max(capacity, 0);
        StopTBSyncType[] types = StopTBSyncType.values();
        while (typeIndex < types.length) {
            StopTBSyncType type = types[typeIndex];
            if (!type.optIn() || !scope.types.contains(type)) {
                typeIndex++;
                after = 0;
                continue;
            }
            if (remaining == 0) break;
            List<Long> keys = changedKeysSince(type, scope, since, after, remaining);
            out.items.addAll(timeBasedItems(type, scope, keys, version, authorisation));
            if (keys.size() < remaining) {
                typeIndex++;
                after = 0;
            } else {
                after = keys.get(keys.size() - 1);
            }
            remaining -= keys.size();
        }
        out.done = typeIndex >= types.length;
        out.typeIndex = typeIndex;
        out.afterKey = after;
        return out;
    }

    private List<Long> changedKeysSince(StopTBSyncType type, Scope scope, long since, long after, int limit) {
        switch (type) {
            case CXR:
                return retestRequestService.changedKeysSince(scope.psm, scope.villages, since, after, limit);
            case CLINICAL_ASSESSMENT:
                return clinicalAssessmentCaseService.changedKeysSince(scope.psm, scope.villages, since, after, limit);
            default:
                return List.of();
        }
    }

    private List<Map<String, Object>> timeBasedItems(StopTBSyncType type, Scope scope, List<Long> keys, long version,
                                                     String authorisation) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (keys.isEmpty()) return items;
        Map<Long, String> records = build(type, keys, scope, authorisation);
        // A deleted retest carries its retestRequestId (the ID in the upsert's data), so the app can drop it
        // by the same ID it stored: {"type":"cxrAssessment","op":"delete","key":..,"data":{"retestRequestId":..}}
        Map<Long, Long> retestIds = type == StopTBSyncType.CXR
                ? retestRequestService.retestIdsForKeys(keys) : Map.of();
        for (Long key : keys) {
            String data = records.get(key);
            if (data != null) {
                items.add(item(type, "upsert", key, version, data));
            } else {
                Long retestRequestId = retestIds.get(key);
                items.add(item(type, "delete", key, version,
                        retestRequestId != null ? "{\"retestRequestId\":" + retestRequestId + "}" : null));
            }
        }
        return items;
    }

    @SuppressWarnings("unchecked")
    private List<Long> keysForBeneficiaries(StopTBSyncType type, Scope scope, List<Long> regIds) {
        jakarta.persistence.Query q = em.createNativeQuery(type.keysForBeneficiariesSql()).setParameter("regIds", regIds);
        if (type.keysForBeneficiariesSql().contains(":psm")) q.setParameter("psm", scope.psm);
        List<Object> rows = q.getResultList();
        List<Long> keys = new ArrayList<>(rows.size());
        for (Object r : rows) keys.add(((Number) r).longValue());
        return keys;
    }

    // ── Records, in the same JSON each type's existing endpoint returns ───────

    private Map<Long, String> build(StopTBSyncType type, List<Long> keys, Scope scope, String authorisation) {
        Map<Long, String> out = new HashMap<>();
        if (keys.isEmpty()) return out;
        try {
            switch (type) {
                case BENEFICIARY:
                    return beneficiaryService.getBeneficiaryRecordsByRegIds(keys, authorisation);
                case TB_SCREENING:
                    stopTBService.getNurseTBScreeningsByIds(keys).forEach((k, m) -> out.put(k, stopTbGson.toJson(m)));
                    return out;
                case GENERAL_EXAMINATION:
                    stopTBService.getGeneralExaminationsByIds(keys).forEach((k, m) -> out.put(k, stopTbGson.toJson(m)));
                    return out;
                case GENERAL_OPD:
                    stopTBService.getGeneralOpdByVisitIds(keys).forEach((k, m) -> out.put(k, stopTbGson.toJson(m)));
                    return out;
                case GENERAL_OPD_LEGACY:
                    stopTBService.getLegacyGeneralOpdByIds(keys).forEach((k, m) -> out.put(k, stopTbGson.toJson(m)));
                    return out;
                case DIAGNOSTICS:
                    stopTBService.getDiagnosticsByIds(keys).forEach((k, m) -> out.put(k, stopTbGson.toJson(m)));
                    return out;
                case TB_SUSPECTED:
                    return tbSuspectedService.getRecordsByIds(keys);
                case TB_CONFIRMED:
                    return tbConfirmedCaseService.getRecordsByIds(keys);
                case FORM_RESPONSE:
                    for (Map.Entry<Long, ?> e : dynamicFormResponseService.getResponsesByIds(keys).entrySet()) {
                        out.put(e.getKey(), objectMapper.writeValueAsString(e.getValue()));
                    }
                    return out;
                case DIAGNOSTIC_ORDER:
                    for (Map.Entry<Long, Map<String, Object>> e : diagnosticOrderService.getOrderRecordsByIds(keys).entrySet()) {
                        out.put(e.getKey(), objectMapper.writeValueAsString(e.getValue()));
                    }
                    return out;
                case CXR:
                    // Same JSON as one row of /diagnostic/retest/getRetestList; only pending ones.
                    for (Map.Entry<Long, PendingRetestDto> e : retestRequestService.pendingByIds(keys).entrySet()) {
                        out.put(e.getKey(), objectMapper.writeValueAsString(e.getValue()));
                    }
                    return out;
                case CLINICAL_ASSESSMENT:
                    // {"beneficiaryId": <id>} while the beneficiary still has a case (not deleted,
                    // assessed or not) in this scope.
                    for (Long benId : clinicalAssessmentCaseService.assessedBeneficiaryIds(scope.psm, scope.villages,
                            keys)) {
                        out.put(benId, "{\"beneficiaryId\":" + benId + "}");
                    }
                    return out;
                default:
                    return out;
            }
        } catch (Exception e) {
            // A failed batch must not turn into deletes on the tablet: fail the whole call, so the
            // token doesn't move and the tablet retries.
            throw new IllegalStateException("Could not build " + type.apiName() + " records: " + e.getMessage(), e);
        }
    }

    private Map<String, Object> item(StopTBSyncType type, String op, long key, long version, String data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type.apiName());
        m.put("op", op);
        m.put("key", key);
        m.put("version", version);
        // The record exactly as the type's existing endpoint returns it, so the app reuses its parser.
        m.put("data", data == null ? null : JsonParser.parseString(data));
        return m;
    }

    private Map<String, Object> page(String serverId, boolean snapshot, List<Map<String, Object>> items,
                                     SyncToken next, boolean hasMore) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("supported", true);
        out.put("serverId", serverId);
        out.put("snapshot", snapshot);
        out.put("items", items);
        out.put("nextToken", next.encode());
        out.put("hasMore", hasMore);
        // Tells the tablet this server creates the X-ray / TrueNat orders a screening refers for
        // (StopTBReferralOrderService), so the tablet can stop placing them itself. Only a camp hub
        // does; servers that predate this send no field, which the tablet reads as false.
        out.put("createsReferralOrders", campConfigService.isCampConfigured());
        return out;
    }

    // The user's services and villages from their role mappings, cached briefly because tablets poll.
    private UserSyncScope userScope(Integer userId) {
        long now = System.currentTimeMillis();
        Map.Entry<Long, UserSyncScope> cached = userScopes.get(userId);
        if (cached != null && now - cached.getKey() < USER_SCOPE_TTL_MS) return cached.getValue();
        UserSyncScope scope = UserSyncScope.fromMappingRows(userServiceRoleRepo.getServiceVillageRows(userId));
        userScopes.put(userId, Map.entry(now, scope));
        return scope;
    }

    // ── Hub state ─────────────────────────────────────────────────────────────

    private String serverId() {
        return String.valueOf(em.createNativeQuery("SELECT @@server_uuid").getSingleResult());
    }

    /**
     * The highest seq a reader may move past. seq is taken when a row is inserted, not when its
     * transaction commits, so a transaction still open may hold a lower seq than lines already
     * committed. Every line it writes is stamped at or after its start, so lines older than the oldest
     * open transaction (information_schema.innodb_trx) are final; the lag also covers the gap between a
     * statement's timestamp and its insert. A long open transaction holds the feed back until it ends.
     */
    private long safePoint() {
        try {
            Object r = em.createNativeQuery("SELECT COALESCE(MAX(seq), 0) FROM db_iemr.t_sync_change_log "
                            + "WHERE changed_at <= (SELECT LEAST(NOW(6), COALESCE(MIN(trx_started), NOW(6))) "
                            + "FROM information_schema.innodb_trx) - INTERVAL " + SAFE_LAG_SECONDS + " SECOND")
                    .getSingleResult();
            return ((Number) r).longValue();
        } catch (Exception e) {
            // innodb_trx needs the PROCESS privilege; without it only the fixed lag protects late commits.
            if (!innodbTrxWarned) {
                logger.warn("STOP-TB changes feed: cannot read information_schema.innodb_trx ({}); "
                        + "using a fixed {} s lag only", e.getMessage(), SAFE_LAG_SECONDS);
                innodbTrxWarned = true;
            }
            Object r = em.createNativeQuery("SELECT COALESCE(MAX(seq), 0) FROM db_iemr.t_sync_change_log "
                            + "WHERE changed_at <= NOW(6) - INTERVAL " + SAFE_LAG_SECONDS + " SECOND")
                    .getSingleResult();
            return ((Number) r).longValue();
        }
    }

    /**
     * True only where the change log exists AND every source table has its insert, update and delete
     * triggers. Otherwise a change could be missed silently, so the feed reports itself unsupported and
     * the app keeps using the full pull.
     */
    @SuppressWarnings("unchecked")
    boolean isSupported() {
        long now = System.currentTimeMillis();
        if (supported != null && now - supportCheckedAt < SUPPORT_CHECK_TTL_MS) return supported;
        boolean ok;
        try {
            Number logTables = (Number) em.createNativeQuery("SELECT COUNT(*) FROM information_schema.tables "
                    + "WHERE table_schema = 'db_iemr' AND table_name = 't_sync_change_log'").getSingleResult();
            Set<String> withAllTriggers = new HashSet<>();
            List<Object[]> rows = em.createNativeQuery("SELECT LOWER(CONCAT(event_object_schema, '.', event_object_table)), "
                    + "COUNT(DISTINCT event_manipulation) FROM information_schema.triggers "
                    + "WHERE trigger_name LIKE 'trg\\_scl\\_%' GROUP BY event_object_schema, event_object_table").getResultList();
            for (Object[] r : rows) {
                String table = (String) r[0];
                // The flow table only decides scope: insert and update are enough (rows are never deleted).
                int needed = FLOW_TABLE.equals(table) ? 2 : 3;
                if (((Number) r[1]).intValue() >= needed) withAllTriggers.add(table);
            }
            List<String> missing = new ArrayList<>();
            for (StopTBSyncType type : StopTBSyncType.values()) {
                for (String table : type.sourceTables()) {
                    if (!withAllTriggers.contains(table)) missing.add(table);
                }
            }
            ok = logTables.intValue() > 0 && missing.isEmpty();
            if (logTables.intValue() > 0 && !missing.isEmpty()) {
                logger.error("STOP-TB changes feed disabled: change-log triggers missing on {}", missing);
            }
        } catch (Exception e) {
            logger.warn("STOP-TB changes feed: could not check the change log: {}", e.getMessage());
            ok = false;
        }
        supported = ok;
        supportCheckedAt = now;
        return ok;
    }

    private static Set<StopTBSyncType> requestedTypes(List<String> names) {
        Set<StopTBSyncType> out = EnumSet.noneOf(StopTBSyncType.class);
        if (names == null || names.isEmpty()) {
            // Opt-in types (cxrAssessment, clinicalAssessment) only when named, so tablets that send no types see no change.
            for (StopTBSyncType t : StopTBSyncType.values()) if (!t.optIn()) out.add(t);
            return out;
        }
        for (StopTBSyncType t : StopTBSyncType.values()) {
            if (names.contains(t.apiName())) out.add(t);
        }
        if (out.isEmpty()) throw new IllegalArgumentException("No known record types in " + names);
        return out;
    }

    /**
     * Version of which beneficiaries the clinicalAssessment type covers. Bump it whenever that set changes
     * (2: every case not deleted, assessed or not; before, only assessed cases), so tokens issued before
     * start one new snapshot instead of missing the records that became eligible without changing.
     */
    static final int CLINICAL_ASSESSMENT_ELIGIBILITY_VERSION = 2;

    private static final class Scope {
        final Integer psm;
        final List<Integer> villages;
        final Set<StopTBSyncType> types;

        Scope(Integer psm, List<Integer> villages, Set<StopTBSyncType> types) {
            this.psm = psm;
            this.villages = villages;
            this.types = types;
        }

        /**
         * The service and villages, plus the clinicalAssessment eligibility version when that type is
         * requested: a token issued under an older eligibility no longer matches, so the tablet gets one new
         * snapshot (with the newly eligible beneficiaries) and then continues incrementally.
         */
        long scopeHash() {
            long hash = UserSyncScope.scopeHash(psm, villages);
            if (!types.contains(StopTBSyncType.CLINICAL_ASSESSMENT)) return hash;
            return Integer.toUnsignedLong((hash + "|ca" + CLINICAL_ASSESSMENT_ELIGIBILITY_VERSION).hashCode());
        }

        long typesMask() {
            long mask = 0;
            for (StopTBSyncType t : types) mask |= 1L << t.ordinal();
            return mask;
        }

        List<String> logEntities() {
            List<String> out = new ArrayList<>();
            for (StopTBSyncType t : types) out.add(t.logEntity());
            return out;
        }
    }
}
