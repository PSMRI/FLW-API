package com.iemr.flw.service.sync;

/**
 * The tablet's opaque sync position. Two kinds:
 *
 *   d.&lt;serverId&gt;.&lt;seq&gt;.&lt;issuedEpochSeconds&gt;.&lt;typesMask&gt;.&lt;scopeHash&gt;
 *       changes after change-log line seq on this hub; the time-based types (see
 *       StopTBSyncServiceImpl#timeBasedChanges) send what changed since issuedEpochSeconds;
 *   d.&lt;serverId&gt;.&lt;seq&gt;.&lt;issuedEpochSeconds&gt;.&lt;typesMask&gt;.&lt;scopeHash&gt;.&lt;timeTypeIndex&gt;.&lt;timeAfterKey&gt;.&lt;timeWindowEnd&gt;
 *       the same, part-way through the time-based changes: the next page continues them at type
 *       timeTypeIndex, after timeAfterKey, and once they are all sent the next token is issued at
 *       timeWindowEnd (captured before they were first read);
 *   s.&lt;serverId&gt;.&lt;snapshotSeq&gt;.&lt;typeIndex&gt;.&lt;afterKey&gt;.&lt;typesMask&gt;.&lt;scopeHash&gt;.&lt;startedEpochSeconds&gt;
 *       part-way through a first download: the next page starts at type typeIndex, after afterKey,
 *       and when it finishes the tablet continues with changes after snapshotSeq, and with time-based
 *       changes since startedEpochSeconds (captured before the first snapshot read). A snapshot token
 *       without startedEpochSeconds (issued before it was added) is still read; it then has none (0).
 *
 * serverId is the hub's MySQL server_uuid, so a token from another hub is never trusted. The issue
 * time lets the hub tell when the log lines a token points after may have been cleaned up.
 * typesMask is the set of record types the token was issued for (bit = StopTBSyncType ordinal): a
 * token only covers those types, so a request for a different set starts a new snapshot. scopeHash
 * is the service and village list the token was issued for (UserSyncScope.scopeHash); a different
 * scope also starts a new snapshot.
 *
 * @author Piramal Swasthya
 */
public final class SyncToken {

    public enum Kind { DELTA, SNAPSHOT }

    private final Kind kind;
    private final String serverId;
    private final long seq;
    private final long issuedAt;
    private final int typeIndex;
    private final long afterKey;
    private final long typesMask;
    private final long scopeHash;
    private final long timeWindowEnd;

    private SyncToken(Kind kind, String serverId, long seq, long issuedAt, int typeIndex, long afterKey,
                      long typesMask, long scopeHash, long timeWindowEnd) {
        this.kind = kind;
        this.serverId = serverId;
        this.seq = seq;
        this.issuedAt = issuedAt;
        this.typeIndex = typeIndex;
        this.afterKey = afterKey;
        this.typesMask = typesMask;
        this.scopeHash = scopeHash;
        this.timeWindowEnd = timeWindowEnd;
    }

    public static SyncToken delta(String serverId, long seq, long issuedAt, long typesMask, long scopeHash) {
        return new SyncToken(Kind.DELTA, serverId, seq, issuedAt, 0, 0, typesMask, scopeHash, 0);
    }

    /**
     * A delta token part-way through the time-based changes: they continue at type timeTypeIndex
     * (StopTBSyncType ordinal), after timeAfterKey; timeWindowEnd (&gt; 0) is the issue time once they are done.
     */
    public static SyncToken delta(String serverId, long seq, long issuedAt, long typesMask, long scopeHash,
                                  int timeTypeIndex, long timeAfterKey, long timeWindowEnd) {
        if (timeWindowEnd <= 0) throw new IllegalArgumentException("timeWindowEnd must be positive");
        return new SyncToken(Kind.DELTA, serverId, seq, issuedAt, timeTypeIndex, timeAfterKey, typesMask, scopeHash,
                timeWindowEnd);
    }

    public static SyncToken snapshot(String serverId, long snapshotSeq, int typeIndex, long afterKey, long typesMask,
                                     long scopeHash, long startedAt) {
        return new SyncToken(Kind.SNAPSHOT, serverId, snapshotSeq, startedAt, typeIndex, afterKey, typesMask, scopeHash,
                0);
    }

    /** null for a missing or unreadable token; the caller then starts a snapshot. */
    public static SyncToken parse(String token) {
        if (token == null || token.isBlank()) return null;
        String[] p = token.trim().split("\\.");
        try {
            if (p.length == 6 && "d".equals(p[0]) && !p[1].isEmpty()) {
                return delta(p[1], Long.parseLong(p[2]), Long.parseLong(p[3]), Long.parseLong(p[4]),
                        Long.parseLong(p[5]));
            }
            if (p.length == 9 && "d".equals(p[0]) && !p[1].isEmpty()) {
                long windowEnd = Long.parseLong(p[8]);
                int timeTypeIndex = Integer.parseInt(p[6]);
                // A negative type index would be read as an array index; such a token is unreadable.
                if (windowEnd <= 0 || timeTypeIndex < 0) return null;
                return delta(p[1], Long.parseLong(p[2]), Long.parseLong(p[3]), Long.parseLong(p[4]),
                        Long.parseLong(p[5]), timeTypeIndex, Long.parseLong(p[7]), windowEnd);
            }
            if ((p.length == 7 || p.length == 8) && "s".equals(p[0]) && !p[1].isEmpty()) {
                int typeIndex = Integer.parseInt(p[3]);
                if (typeIndex < 0) return null;
                return snapshot(p[1], Long.parseLong(p[2]), typeIndex, Long.parseLong(p[4]),
                        Long.parseLong(p[5]), Long.parseLong(p[6]), p.length == 8 ? Long.parseLong(p[7]) : 0);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return null;
    }

    public String encode() {
        if (kind == Kind.SNAPSHOT) {
            return "s." + serverId + "." + seq + "." + typeIndex + "." + afterKey + "." + typesMask + "." + scopeHash
                    + "." + issuedAt;
        }
        String d = "d." + serverId + "." + seq + "." + issuedAt + "." + typesMask + "." + scopeHash;
        return timeWindowEnd > 0 ? d + "." + typeIndex + "." + afterKey + "." + timeWindowEnd : d;
    }

    public Kind kind() {
        return kind;
    }

    public String serverId() {
        return serverId;
    }

    /** DELTA: last change-log line applied. SNAPSHOT: the line changes continue from afterwards. */
    public long seq() {
        return seq;
    }

    /**
     * DELTA: the time-based changes start here (less a margin). SNAPSHOT: when the snapshot started,
     * where the time-based changes start once it is done; 0 if unknown.
     */
    public long issuedAt() {
        return issuedAt;
    }

    /** SNAPSHOT: the type the next page starts at. DELTA part-way through time-based changes: theirs. */
    public int typeIndex() {
        return typeIndex;
    }

    /** SNAPSHOT: the last key sent of typeIndex. DELTA part-way through time-based changes: theirs. */
    public long afterKey() {
        return afterKey;
    }

    public long typesMask() {
        return typesMask;
    }

    public long scopeHash() {
        return scopeHash;
    }

    /** DELTA only: true while time-based changes are part-way sent (typeIndex, afterKey, timeWindowEnd apply). */
    public boolean timeBasedInProgress() {
        return kind == Kind.DELTA && timeWindowEnd > 0;
    }

    /** DELTA part-way through time-based changes: the issue time once they are all sent. */
    public long timeWindowEnd() {
        return timeWindowEnd;
    }

    @Override
    public String toString() {
        return encode();
    }
}
