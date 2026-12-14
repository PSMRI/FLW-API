package com.iemr.flw.service.impl;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.locks.ReentrantLock;

/**
 * STOP-798: makes requests for the same beneficiary run one after another, so two requests arriving
 * together cannot both find no visit / screening and both insert one.
 *
 * The camp laptop runs a single FLW-API, so an in-memory lock is enough. A fixed set of locks is
 * shared by all beneficiaries (a beneficiary always maps to the same lock), so memory does not grow.
 *
 * Call runLocked from outside the @Transactional service method: the lock must be released only
 * after the transaction has committed, otherwise the next request may still not see the new rows.
 */
@Component
public class BeneficiaryLocks {

    private static final int LOCK_COUNT = 256;

    private final ReentrantLock[] locks = new ReentrantLock[LOCK_COUNT];

    public BeneficiaryLocks() {
        for (int i = 0; i < LOCK_COUNT; i++) {
            locks[i] = new ReentrantLock();
        }
    }

    /** Runs work while holding the locks of all the given beneficiaries. */
    public <T> T runLocked(List<Long> beneficiaryRegIDs, Callable<T> work) throws Exception {
        // Taking the locks always in ascending order means two requests can never wait on each other.
        TreeSet<Integer> lockIndexes = new TreeSet<>();
        for (Long beneficiaryRegID : beneficiaryRegIDs) {
            if (beneficiaryRegID != null) {
                lockIndexes.add(lockIndexFor(beneficiaryRegID));
            }
        }

        List<ReentrantLock> held = new ArrayList<>();
        try {
            for (Integer index : lockIndexes) {
                ReentrantLock lock = locks[index];
                lock.lock();
                held.add(lock);
            }
            return work.call();
        } finally {
            for (ReentrantLock lock : held) {
                lock.unlock();
            }
        }
    }

    private int lockIndexFor(Long beneficiaryRegID) {
        return (int) Math.floorMod(beneficiaryRegID, (long) LOCK_COUNT);
    }
}
