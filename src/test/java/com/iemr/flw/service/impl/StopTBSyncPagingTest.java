package com.iemr.flw.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.flw.dto.PendingRetestDto;
import com.iemr.flw.repo.iemr.UserServiceRoleRepo;
import com.iemr.flw.service.CampConfigService;
import com.iemr.flw.service.ClinicalAssessmentCaseService;
import com.iemr.flw.service.RetestRequestService;
import com.iemr.flw.service.sync.SyncToken;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Time-based changes (cxrAssessment, clinicalAssessment) paged within the limit, and their watermark. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StopTBSyncPagingTest {

    private static final int PSM = 1728;
    private static final List<String> TYPES = List.of("cxrAssessment", "clinicalAssessment");
    // retest requests 1..12: odd ones still pending (upsert), even ones done (delete); clinical bens 101..108
    private static final List<Long> RETESTS = range(1, 12);
    private static final List<Long> BENS = range(101, 108);

    @Mock EntityManager em;
    @Mock RetestRequestService retestRequestService;
    @Mock ClinicalAssessmentCaseService clinicalAssessmentCaseService;
    @Mock CampConfigService campConfigService;
    @Mock UserServiceRoleRepo userServiceRoleRepo;
    @Spy ObjectMapper objectMapper = new ObjectMapper();
    @InjectMocks StopTBSyncServiceImpl service;

    private final List<Long> sinceSeen = new ArrayList<>();
    /** Change-log rows the next delta reads (entity, row_pk, seq, op, scoped); none by default. */
    private final List<Object[]> logRows = new ArrayList<>();
    private final Map<String, Object> logParams = new HashMap<>();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "supported", true);
        ReflectionTestUtils.setField(service, "supportCheckedAt", Long.MAX_VALUE / 2);
        when(userServiceRoleRepo.getServiceVillageRows(anyInt()))
                .thenReturn(List.<Object[]>of(new Object[]{PSM, "57151"}));
        when(em.createNativeQuery(anyString())).thenAnswer(inv -> fakeQuery(inv.getArgument(0)));

        when(retestRequestService.changedKeysSince(eq(PSM), anyList(), anyLong(), anyLong(), anyInt()))
                .thenAnswer(inv -> page(RETESTS, inv.getArgument(2), inv.getArgument(3), inv.getArgument(4)));
        when(clinicalAssessmentCaseService.changedKeysSince(eq(PSM), anyList(), anyLong(), anyLong(), anyInt()))
                .thenAnswer(inv -> page(BENS, inv.getArgument(2), inv.getArgument(3), inv.getArgument(4)));
        when(retestRequestService.pendingByIds(anyList())).thenAnswer(inv -> {
            Map<Long, PendingRetestDto> m = new LinkedHashMap<>();
            for (Long k : (List<Long>) inv.getArgument(0)) if (k % 2 == 1) m.put(k, new PendingRetestDto());
            return m;
        });
        when(retestRequestService.retestIdsForKeys(anyList())).thenAnswer(inv -> {
            Map<Long, Long> m = new HashMap<>();
            for (Long k : (List<Long>) inv.getArgument(0)) m.put(k, k + 1000);
            return m;
        });
        when(clinicalAssessmentCaseService.assessedBeneficiaryIds(eq(PSM), anyList(), anyList()))
                .thenAnswer(inv -> new LinkedHashSet<>((List<Long>) inv.getArgument(2)));
    }

    @Test
    void oldDeltaTokenWithRoomForAllGivesTheSameSinglePageAsBefore() {
        SyncToken base = finishedSnapshotToken();
        long issued = System.currentTimeMillis() / 1000 - 3600;
        String oldToken = SyncToken.delta("srv-1", 100, issued, base.typesMask(), base.scopeHash()).encode();
        sinceSeen.clear();

        long before = nowSec();
        Map<String, Object> out = call(oldToken, 500);
        long after = nowSec();

        assertEquals(20, items(out).size());
        assertEquals(expectedAll(), keysOf(items(out)));
        assertEquals(false, out.get("hasMore"));
        SyncToken next = SyncToken.parse((String) out.get("nextToken"));
        assertFalse(next.timeBasedInProgress());
        assertEquals(6, ((String) out.get("nextToken")).split("\\.").length, "short delta token, as before");
        assertTrue(next.issuedAt() >= before && next.issuedAt() <= after);
        assertTrue(sinceSeen.stream().allMatch(s -> s == issued - 300), "window starts at issuedAt - 5 min, as before");
        // deletes still carry the retestRequestId
        Map<String, Object> del = items(out).stream()
                .filter(i -> "delete".equals(i.get("op")) && "cxrAssessment".equals(i.get("type"))).findFirst().orElseThrow();
        assertEquals("{\"retestRequestId\":" + ((Long) del.get("key") + 1000) + "}", String.valueOf(del.get("data")));
    }

    @Test
    void smallLimitSendsEveryRecordOnceAcrossPagesAndKeepsTheWindow() throws Exception {
        SyncToken base = finishedSnapshotToken();
        long issued = System.currentTimeMillis() / 1000 - 3600;
        String token = SyncToken.delta("srv-1", 100, issued, base.typesMask(), base.scopeHash()).encode();
        sinceSeen.clear();

        List<Map<String, Object>> all = new ArrayList<>();
        long firstBefore = nowSec(), firstAfter = 0;
        int pages = 0;
        Map<String, Object> out;
        do {
            out = call(token, 5);
            if (pages == 0) firstAfter = nowSec();
            pages++;
            assertTrue(items(out).size() <= 5, "page within the limit");
            all.addAll(items(out));
            token = (String) out.get("nextToken");
            if (Boolean.TRUE.equals(out.get("hasMore"))) {
                assertTrue(SyncToken.parse(token).timeBasedInProgress());
                assertEquals(issued, SyncToken.parse(token).issuedAt(), "issue time kept until all are sent");
                Thread.sleep(1100);
            }
        } while (Boolean.TRUE.equals(out.get("hasMore")) && pages < 20);

        // 20 records, 5 a page; an exactly full last page is followed by an empty one (keyset paging)
        assertTrue(pages == 4 || pages == 5, "pages: " + pages);
        assertEquals(expectedAll(), keysOf(all));
        assertEquals(all.size(), keysOf(all).size(), "no record twice");
        assertTrue(sinceSeen.stream().allMatch(s -> s == issued - 300), "one window across all pages");
        SyncToken last = SyncToken.parse(token);
        assertFalse(last.timeBasedInProgress());
        assertTrue(last.issuedAt() >= firstBefore && last.issuedAt() <= firstAfter,
                "next window starts at the watermark read before the first page's queries");
    }

    @Test
    void snapshotHandsItsStartTimeToTheFirstDelta() throws Exception {
        long before = nowSec();
        Map<String, Object> out = call(null, 5);
        long after = nowSec();
        int pages = 1;
        Set<String> sent = new HashSet<>(keysOf(items(out)));
        while (Boolean.TRUE.equals(out.get("hasMore")) && pages < 20) {
            Thread.sleep(1100);
            out = call((String) out.get("nextToken"), 5);
            sent.addAll(keysOf(items(out)));
            pages++;
        }
        assertTrue(pages >= 3);
        assertEquals(RETESTS.stream().filter(k -> k % 2 == 1).count() + BENS.size(), sent.size(),
                "snapshot sends the pending retests and the assessed beneficiaries, as before");
        SyncToken delta = SyncToken.parse((String) out.get("nextToken"));
        assertEquals(SyncToken.Kind.DELTA, delta.kind());
        assertTrue(delta.issuedAt() >= before && delta.issuedAt() <= after,
                "first delta starts from when the snapshot started, not when it finished");
    }

    @Test
    void snapshotTokenFromBeforeTheChangeStillFinishes() {
        SyncToken base = finishedSnapshotToken();
        String legacy = "s.srv-1.100.0.0." + base.typesMask() + "." + base.scopeHash(); // 7 parts, no start time
        long before = nowSec();
        Map<String, Object> out = call(legacy, 500);
        assertEquals(true, out.get("snapshot"));
        assertEquals(false, out.get("hasMore"));
        SyncToken delta = SyncToken.parse((String) out.get("nextToken"));
        assertEquals(SyncToken.Kind.DELTA, delta.kind());
        assertTrue(delta.issuedAt() >= before, "old token: issued when the snapshot finishes, as before");
    }

    @Test
    void beneficiaryEnteringTheVillagesBringsItsRetestsAndCasesWithoutBeneficiaryRequested() {
        SyncToken base = finishedSnapshotToken();
        String token = SyncToken.delta("srv-1", 100, nowSec(), base.typesMask(), base.scopeHash()).encode();
        // reg 5001 came into scope (op 'S'); nothing of its retests / cases changed by time
        logRows.add(new Object[]{"beneficiary", 5001L, 150L, "S", 1});
        when(retestRequestService.changedKeysSince(eq(PSM), anyList(), anyLong(), anyLong(), anyInt())).thenReturn(new ArrayList<>());
        when(clinicalAssessmentCaseService.changedKeysSince(eq(PSM), anyList(), anyLong(), anyLong(), anyInt())).thenReturn(new ArrayList<>());

        Map<String, Object> out = call(token, 500);

        assertEquals(1, logParams.get("scopeEntryOnly"), "beneficiary 'S' lines read for the opt-in types");
        assertEquals(Set.of("cxrAssessment:upsert:3", "clinicalAssessment:upsert:104"), keysOf(items(out)),
                "the entering beneficiary's pending retest and assessed case; no beneficiary record itself");
    }

    @Test
    void clinicalAssessmentTokenFromBeforeTheEligibilityChangeStartsOneSnapshot() {
        SyncToken current = finishedSnapshotToken();
        long oldScopeHash = com.iemr.flw.service.sync.UserSyncScope.scopeHash(PSM, List.of(57151)); // pre-version hash
        assertNotEquals(oldScopeHash, current.scopeHash(), "clinicalAssessment tokens carry the eligibility version");

        String oldToken = SyncToken.delta("srv-1", 100, nowSec(), current.typesMask(), oldScopeHash).encode();
        Map<String, Object> out = call(oldToken, 500);
        assertEquals(true, out.get("snapshot"), "an old-contract token gets a new snapshot (the backfill)");
        assertTrue(keysOf(items(out)).containsAll(
                        BENS.stream().map(b -> "clinicalAssessment:upsert:" + b).collect(Collectors.toSet())),
                "the snapshot sends every beneficiary in scope");

        String newToken = SyncToken.delta("srv-1", 100, nowSec(), current.typesMask(), current.scopeHash()).encode();
        assertEquals(false, call(newToken, 500).get("snapshot"), "a token after the backfill stays incremental");
    }

    // ── helpers ──

    private SyncToken finishedSnapshotToken() {
        Map<String, Object> out = call(null, 500);
        assertEquals(false, out.get("hasMore"));
        return SyncToken.parse((String) out.get("nextToken"));
    }

    private Map<String, Object> call(String token, int limit) {
        return service.getChanges(7, token, PSM, List.of(57151), TYPES, limit, "auth");
    }

    private List<Long> page(List<Long> all, long since, long after, int limit) {
        sinceSeen.add(since);
        return all.stream().filter(k -> k > after).sorted().limit(limit).collect(Collectors.toList());
    }

    private Query fakeQuery(String sql) {
        Map<String, Object> params = new HashMap<>();
        Query q = mock(Query.class);
        when(q.setParameter(anyString(), any())).thenAnswer(inv -> {
            params.put(inv.getArgument(0), inv.getArgument(1));
            return q;
        });
        if (sql.contains("t_sync_change_log l JOIN")) {
            when(q.getResultList()).thenAnswer(inv -> {
                logParams.putAll(params);
                return new ArrayList<>(logRows);
            });
            return q;
        }
        if (sql.equals(RetestRequestService.SYNC_KEYS_FOR_BENEFICIARIES_SQL)) {
            when(q.getResultList()).thenReturn(new ArrayList<>(List.of(3L)));
            return q;
        }
        if (sql.equals(ClinicalAssessmentCaseService.SYNC_KEYS_FOR_BENEFICIARIES_SQL)) {
            when(q.getResultList()).thenReturn(new ArrayList<>(List.of(104L)));
            return q;
        }
        if (sql.contains("server_uuid")) when(q.getSingleResult()).thenReturn("srv-1");
        else if (sql.contains("MAX(seq)")) when(q.getSingleResult()).thenReturn(100L);
        when(q.getResultList()).thenAnswer(inv -> {
            if (sql.equals(RetestRequestService.SYNC_SNAPSHOT_KEY_SQL)) {
                return snap(RETESTS.stream().filter(k -> k % 2 == 1).toList(), params);
            }
            if (sql.equals(ClinicalAssessmentCaseService.SYNC_SNAPSHOT_KEY_SQL)) return snap(BENS, params);
            return new ArrayList<>(); // change log: no lines
        });
        return q;
    }

    private static List<Object> snap(List<Long> keys, Map<String, Object> p) {
        long after = ((Number) p.get("after")).longValue();
        int limit = ((Number) p.get("limit")).intValue();
        return keys.stream().filter(k -> k > after).sorted().limit(limit).collect(Collectors.toList());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> out) {
        return (List<Map<String, Object>>) out.get("items");
    }

    private static Set<String> keysOf(List<Map<String, Object>> items) {
        return items.stream().map(i -> i.get("type") + ":" + i.get("op") + ":" + i.get("key")).collect(Collectors.toSet());
    }

    private static Set<String> expectedAll() {
        Set<String> s = new HashSet<>();
        for (Long k : RETESTS) s.add("cxrAssessment:" + (k % 2 == 1 ? "upsert" : "delete") + ":" + k);
        for (Long b : BENS) s.add("clinicalAssessment:upsert:" + b);
        return s;
    }

    private static List<Long> range(long a, long b) {
        List<Long> l = new ArrayList<>();
        for (long i = a; i <= b; i++) l.add(i);
        return l;
    }

    private static long nowSec() {
        return System.currentTimeMillis() / 1000;
    }
}
