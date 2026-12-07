package com.iemr.flw.service.sync;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SyncTokenTest {

    private static final String UUID = "3f2a6c1e-1b2c-11ef-9f1a-0242ac120002";

    @Test
    void deltaRoundTrips() {
        SyncToken t = SyncToken.parse(SyncToken.delta(UUID, 1000, 1761700000L, 0b101, 42L).encode());
        assertEquals(SyncToken.Kind.DELTA, t.kind());
        assertEquals(UUID, t.serverId());
        assertEquals(1000, t.seq());
        assertEquals(1761700000L, t.issuedAt());
        assertEquals(0b101, t.typesMask());
        assertEquals(42L, t.scopeHash());
    }

    @Test
    void snapshotRoundTrips() {
        SyncToken t = SyncToken.parse(SyncToken.snapshot(UUID, 5230, 3, 900, 7, 99L, 1761700000L).encode());
        assertEquals(SyncToken.Kind.SNAPSHOT, t.kind());
        assertEquals(5230, t.seq());
        assertEquals(3, t.typeIndex());
        assertEquals(900, t.afterKey());
        assertEquals(7, t.typesMask());
        assertEquals(99L, t.scopeHash());
        assertEquals(1761700000L, t.issuedAt());
        assertFalse(t.timeBasedInProgress());
    }

    @Test
    void snapshotTokenWithoutStartTimeIsStillRead() {
        // issued before snapshot tokens carried their start time
        SyncToken t = SyncToken.parse("s." + UUID + ".5230.3.900.7.99");
        assertEquals(SyncToken.Kind.SNAPSHOT, t.kind());
        assertEquals(3, t.typeIndex());
        assertEquals(900, t.afterKey());
        assertEquals(0, t.issuedAt());
    }

    @Test
    void deltaWithoutTimeBasedCursorKeepsItsShortForm() {
        SyncToken t = SyncToken.delta(UUID, 1000, 1761700000L, 0b101, 42L);
        assertEquals("d." + UUID + ".1000.1761700000.5.42", t.encode());
        assertFalse(t.timeBasedInProgress());
    }

    @Test
    void deltaPartWayThroughTimeBasedChangesRoundTrips() {
        SyncToken t = SyncToken.parse(
                SyncToken.delta(UUID, 1000, 1761700000L, 0b101, 42L, 10, 345L, 1761700600L).encode());
        assertEquals(SyncToken.Kind.DELTA, t.kind());
        assertEquals(1000, t.seq());
        assertEquals(1761700000L, t.issuedAt());
        assertEquals(0b101, t.typesMask());
        assertEquals(42L, t.scopeHash());
        assertTrue(t.timeBasedInProgress());
        assertEquals(10, t.typeIndex());
        assertEquals(345L, t.afterKey());
        assertEquals(1761700600L, t.timeWindowEnd());
    }

    @Test
    void unreadableTokensMeanStartOver() {
        assertNull(SyncToken.parse(null));
        assertNull(SyncToken.parse(""));
        assertNull(SyncToken.parse("garbage"));
        assertNull(SyncToken.parse("d." + UUID + ".x.1.1.1"));
        assertNull(SyncToken.parse("d." + UUID + ".1.1.1"));    // no scope: issued before scope was bound
        assertNull(SyncToken.parse("d..1.1.1.1"));
        assertNull(SyncToken.parse("q." + UUID + ".1.1"));
        assertNull(SyncToken.parse("d." + UUID + ".1.1.1.1.10.5.0"));   // a time-based cursor needs a window end
        assertNull(SyncToken.parse("d." + UUID + ".1.1.1.1.10.5"));
        assertNull(SyncToken.parse("d." + UUID + ".1.1.1.1.-1.5.100"));  // negative time-based type index
        assertNull(SyncToken.parse("s." + UUID + ".1.-1.0.1.1.100"));     // negative snapshot type index
    }

    @Test
    void everyLogEntityMapsToOneType() {
        for (StopTBSyncType t : StopTBSyncType.values()) {
            assertSame(t, StopTBSyncType.fromLogEntity(t.logEntity()));
        }
        assertNull(StopTBSyncType.fromLogEntity("unknown"));
    }
}
