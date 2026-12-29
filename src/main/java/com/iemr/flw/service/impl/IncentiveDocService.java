package com.iemr.flw.service.impl;

import java.util.Base64;
import org.springframework.web.multipart.MultipartFile;

import com.iemr.flw.domain.iemr.IncentiveActivity;
import com.iemr.flw.domain.iemr.IncentiveActivityDoc;
import com.iemr.flw.domain.iemr.IncentiveActivityRecord;
import com.iemr.flw.domain.iemr.IncentiveDoc;
import com.iemr.flw.dto.iemr.UserServiceRoleDTO;
import com.iemr.flw.repo.identity.BeneficiaryRepo;
import com.iemr.flw.repo.iemr.IncentiveActivityDocRepo;
import com.iemr.flw.repo.iemr.IncentiveRecordRepo;
import com.iemr.flw.repo.iemr.IncentivesRepo;
import com.iemr.flw.repo.iemr.UserServiceRoleRepo;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Incentive documents: for an incentive whose activity is backed by an image / file on its form
 * (see IncentiveDocSources), keeps those documents in incentive_activity_doc with the incentive,
 * the beneficiary id and the beneficiary name, and sets isEligible: true when at least one
 * document was uploaded, false when none was. Applies to ASHAs of the states in
 * incentive.doc.state-ids (default 5); other states keep isEligible as their form set it.
 * <ul>
 * <li>a new incentive record: synced after its save commits (IncentiveRecordDocListener);</li>
 * <li>a document uploaded later: the pending sync re-checks not-eligible records every 30 minutes;</li>
 * <li>a document uploaded later through an API that sets isEligible itself: syncAfterCommit;</li>
 * <li>the payment request (SSD portal) carries the documents of each activity's records
 * (paymentDocs); a record whose documents were not copied yet is read from its form then;</li>
 * <li>documents uploaded on the incentive itself (POST /incentive/update, uploadDocs) are kept with
 * source_table = INCENTIVE_UPLOAD, are never replaced by the form sync, and make the record eligible.</li>
 * </ul>
 */
@Service
public class IncentiveDocService implements ApplicationContextAware {

    private static final Logger logger = LoggerFactory.getLogger(IncentiveDocService.class);

    /** source_table of a document uploaded on the incentive (not taken from a form). */
    public static final String UPLOAD_SOURCE = "INCENTIVE_UPLOAD";
    private static volatile ApplicationContext context;

    @Value("${incentive.doc.state-ids:5}")
    private String stateIds;

    @Value("${incentive.doc.pending-sync-months:3}")
    private int pendingSyncMonths;

    @PersistenceContext(unitName = "db_iemr")
    private EntityManager em;

    @Autowired
    private IncentiveRecordRepo recordRepo;

    @Autowired
    private IncentivesRepo incentivesRepo;

    @Autowired
    private IncentiveActivityDocRepo docRepo;

    @Autowired
    private UserServiceRoleRepo userRepo;

    @Autowired
    private BeneficiaryRepo beneficiaryRepo;

    @Autowired
    private IncentiveDocSources sources;

    private final Map<Integer, Integer> stateByAsha = new ConcurrentHashMap<>();

    @Override
    public void setApplicationContext(ApplicationContext ctx) throws BeansException {
        context = ctx;
    }

    /** The Spring proxy, so @Transactional applies when called from the entity listener or the job. */
    private static IncentiveDocService proxy() {
        return context == null ? null : context.getBean(IncentiveDocService.class);
    }

    /** Called when an incentive record is inserted: sync once the save is committed. */
    public static void afterInsert(Long recordId) {
        syncAfterCommit(recordId);
    }

    /**
     * Syncs the record's documents and isEligible once the current transaction commits (at once
     * when there is none), so a form saved in the same transaction is seen. Call it after a
     * document is uploaded to the form of an existing incentive.
     */
    public static void syncAfterCommit(Long recordId) {
        IncentiveDocService service = proxy();
        if (service == null || recordId == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    service.syncQuietly(recordId);
                }
            });
        } else {
            service.syncQuietly(recordId);
        }
    }

    public void syncQuietly(Long recordId) {
        try {
            IncentiveDocService p = proxy();
            (p != null ? p : this).sync(recordId);
        } catch (RuntimeException e) {
            logger.warn("Incentive documents sync failed for incentive {}: {}", recordId, e.getMessage());
        }
    }

    /**
     * Saves the form documents of the incentive with its beneficiary and sets isEligible.
     *
     * @return the eligibility set, or null when the record does not take documents
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Boolean sync(Long recordId) {
        IncentiveActivityRecord r = recordRepo.findById(recordId).orElse(null);
        IncentiveActivity activity = docActivity(r);
        if (activity == null) {
            return null;
        }
        boolean eligible = !saveDocs(r, activity).isEmpty();
        if (!Objects.equals(r.getIsEligible(), eligible)) {
            // native update: only this column, no entity callbacks
            em.createNativeQuery("UPDATE db_iemr.incentive_activity_record SET is_eligible = :e WHERE id = :id")
                    .setParameter("e", eligible).setParameter("id", recordId).executeUpdate();
        }
        return eligible;
    }

    /**
     * Copies the form documents of the incentive (isEligible is left as it is) and returns them
     * for the payment request; empty when the record does not take documents or has none.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<IncentiveDoc> refreshDocs(Long recordId) {
        IncentiveActivityRecord r = recordRepo.findById(recordId).orElse(null);
        IncentiveActivity activity = docActivity(r);
        return activity == null ? new ArrayList<>() : toPaymentDocs(saveDocs(r, activity));
    }

    /** The record's activity when it is backed by form documents and the ASHA's state applies. */
    private IncentiveActivity docActivity(IncentiveActivityRecord r) {
        if (r == null || r.getActivityId() == null) {
            return null;
        }
        IncentiveActivity activity = incentivesRepo.findById(r.getActivityId()).orElse(null);
        if (activity == null || !sources.hasSources(activity.getName(), activity.getGroup())
                || !appliesTo(r.getAshaId())) {
            return null;
        }
        return activity;
    }

    /**
     * Keeps the form documents in incentive_activity_doc equal to the form's; documents uploaded on
     * the incentive stay. Returns all the record's documents (form, then uploaded).
     */
    private List<IncentiveActivityDoc> saveDocs(IncentiveActivityRecord r, IncentiveActivity activity) {
        Long recordId = r.getId();
        List<IncentiveDocSources.Doc> docs = sources.find(activity.getName(), activity.getGroup(), r.getAshaId(), r);
        List<IncentiveActivityDoc> saved = docRepo.findByIncentiveRecordIdOrderByIdAsc(recordId);
        List<IncentiveActivityDoc> uploaded = saved.stream().filter(d -> UPLOAD_SOURCE.equals(d.getSourceTable()))
                .collect(Collectors.toList());
        List<IncentiveActivityDoc> fromForm = saved.stream().filter(d -> !UPLOAD_SOURCE.equals(d.getSourceTable()))
                .collect(Collectors.toList());
        if (same(fromForm, docs)) {
            return saved;
        }
        docRepo.deleteFormDocs(recordId, UPLOAD_SOURCE);
        String benName = benName(r);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        List<IncentiveActivityDoc> out = new ArrayList<>();
        for (IncentiveDocSources.Doc d : docs) {
            IncentiveActivityDoc doc = new IncentiveActivityDoc();
            doc.setIncentiveRecordId(recordId);
            doc.setActivityId(r.getActivityId());
            doc.setAshaId(r.getAshaId());
            doc.setBenId(r.getBenId() != null && r.getBenId() > 0 ? r.getBenId() : null);
            doc.setBenName(benName);
            doc.setSourceTable(d.source());
            doc.setDoc(d.content());
            doc.setCreatedDate(now);
            out.add(docRepo.save(doc));
        }
        out.addAll(uploaded);
        return out;
    }

    /**
     * POST /incentive/update: documents uploaded on an incentive from the incentive screen. Saves each
     * file (Base64, as the forms store images) in incentive_activity_doc with the incentive, the
     * beneficiary and source_table = INCENTIVE_UPLOAD, and sets the incentive's isEligible to true.
     *
     * @param recordId incentive_activity_record.id
     * @param userId   ASHA sending it; when given it must be the incentive's ASHA
     */
    @Transactional
    public Map<String, Object> uploadDocs(Long recordId, Integer userId, List<MultipartFile> files) {
        if (recordId == null) {
            throw new IllegalArgumentException("id (incentive record id) is required");
        }
        List<MultipartFile> uploads = files == null ? List.of()
                : files.stream().filter(f -> f != null && !f.isEmpty()).collect(Collectors.toList());
        if (uploads.isEmpty()) {
            throw new IllegalArgumentException("No images provided");
        }
        IncentiveActivityRecord r = recordRepo.findById(recordId)
                .orElseThrow(() -> new IllegalArgumentException("Incentive record " + recordId + " not found"));
        if (userId != null && r.getAshaId() != null && !userId.equals(r.getAshaId())) {
            throw new IllegalArgumentException("Incentive record " + recordId + " belongs to another ASHA");
        }
        String benName = benName(r);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        for (MultipartFile file : uploads) {
            String content;
            try {
                content = Base64.getEncoder().encodeToString(file.getBytes());
            } catch (java.io.IOException e) {
                throw new IllegalArgumentException("File " + file.getOriginalFilename() + " could not be read");
            }
            IncentiveActivityDoc doc = new IncentiveActivityDoc();
            doc.setIncentiveRecordId(recordId);
            doc.setActivityId(r.getActivityId());
            doc.setAshaId(r.getAshaId());
            doc.setBenId(r.getBenId() != null && r.getBenId() > 0 ? r.getBenId() : null);
            doc.setBenName(benName);
            doc.setSourceTable(UPLOAD_SOURCE);
            doc.setDoc(content);
            doc.setCreatedDate(now);
            docRepo.save(doc);
        }
        // native update: only this column, no entity callbacks
        em.createNativeQuery("UPDATE db_iemr.incentive_activity_record SET is_eligible = 1 WHERE id = :id")
                .setParameter("id", recordId).executeUpdate();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("incentiveRecordId", recordId);
        out.put("activityId", r.getActivityId());
        out.put("documentsSaved", uploads.size());
        out.put("documentsTotal", docRepo.findByIncentiveRecordIdOrderByIdAsc(recordId).size());
        out.put("isEligible", true);
        return out;
    }

    /** Documents uploaded after the incentive was created: re-check not-eligible records of the last months. */
    @Scheduled(cron = "${incentive.doc.pending-sync-cron:0 */30 * * * *}", zone = "Asia/Kolkata")
    public void syncPending() {
        IncentiveDocService p = proxy();
        if (p == null) {
            return;
        }
        List<Long> ids = p.pendingRecordIds();
        int eligible = 0;
        for (Long id : ids) {
            try {
                if (Boolean.TRUE.equals(p.sync(id))) {
                    eligible++;
                }
            } catch (RuntimeException e) {
                logger.warn("Pending incentive documents sync failed for incentive {}: {}", id, e.getMessage());
            }
        }
        if (!ids.isEmpty()) {
            logger.info("Incentive documents: {} pending records checked, {} now eligible", ids.size(), eligible);
        }
    }

    /** Not-eligible records of document activities, of ASHAs in the configured states. */
    @Transactional(readOnly = true)
    public List<Long> pendingRecordIds() {
        Set<String> names = sources.activityNames();
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("SELECT r.id, r.asha_id FROM db_iemr.incentive_activity_record r "
                + "JOIN db_iemr.m_incentive_activity a ON a.id = r.activity_id WHERE r.is_eligible = 0 "
                + "AND r.created_date >= :since AND UPPER(TRIM(a.name)) IN (:names)")
                .setParameter("since", java.sql.Date.valueOf(LocalDate.now().minusMonths(pendingSyncMonths)))
                .setParameter("names", names).getResultList();
        List<Long> ids = new ArrayList<>();
        for (Object[] row : rows) {
            Integer asha = row[1] == null ? null : ((Number) row[1]).intValue();
            if (appliesTo(asha)) {
                ids.add(((Number) row[0]).longValue());
            }
        }
        return ids;
    }

    /**
     * Documents of the given records for the payment request (SSD portal): ben_id, ben_name, doc.
     * A record with no document copied yet (created before this feature, or its document uploaded
     * later through an API that set isEligible itself) is read from its form now. Not
     * transactional on purpose: refreshDocs commits in its own transaction.
     */
    public List<IncentiveDoc> paymentDocs(Collection<IncentiveActivityRecord> records) {
        List<Long> ids = records.stream().map(IncentiveActivityRecord::getId).filter(Objects::nonNull).distinct()
                .toList();
        if (ids.isEmpty()) {
            return new ArrayList<>();
        }
        Map<Long, List<IncentiveActivityDoc>> saved = docRepo.findByIncentiveRecordIdInOrderByIdAsc(ids).stream()
                .collect(Collectors.groupingBy(IncentiveActivityDoc::getIncentiveRecordId, LinkedHashMap::new,
                        Collectors.toList()));
        IncentiveDocService p = proxy();
        List<IncentiveDoc> out = new ArrayList<>();
        for (Long id : ids) {
            List<IncentiveActivityDoc> docs = saved.get(id);
            if (docs != null && !docs.isEmpty()) {
                out.addAll(toPaymentDocs(docs));
                continue;
            }
            try {
                out.addAll((p != null ? p : this).refreshDocs(id));
            } catch (RuntimeException e) {
                logger.warn("Incentive documents for payment failed for incentive {}: {}", id, e.getMessage());
            }
        }
        return out;
    }

    private static List<IncentiveDoc> toPaymentDocs(List<IncentiveActivityDoc> docs) {
        return docs.stream()
                .map(d -> new IncentiveDoc(d.getBenId() == null ? null : String.valueOf(d.getBenId()), d.getBenName(),
                        d.getDoc()))
                .collect(Collectors.toList());
    }

    /**
     * Documents of the given incentive records, grouped by record id, oldest first. One query per
     * 500 records; the ids are written into the SQL as numbers (Hibernate 6.4 here fails on
     * IN (:list) bindings, see WorklistPagePrefetch) and are Long values, so only digits get in.
     */
    @Transactional(readOnly = true)
    public Map<Long, List<IncentiveActivityDoc>> docsByRecordIds(Collection<Long> recordIds) {
        Map<Long, List<IncentiveActivityDoc>> out = new LinkedHashMap<>();
        List<Long> ids = recordIds == null ? List.of()
                : recordIds.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
        for (int i = 0; i < ids.size(); i += 500) {
            String in = ids.subList(i, Math.min(ids.size(), i + 500)).stream().map(String::valueOf)
                    .collect(Collectors.joining(","));
            @SuppressWarnings("unchecked")
            List<IncentiveActivityDoc> rows = em.createNativeQuery("SELECT * FROM db_iemr.incentive_activity_doc "
                    + "WHERE incentive_record_id IN (" + in + ") ORDER BY id", IncentiveActivityDoc.class).getResultList();
            for (IncentiveActivityDoc d : rows) {
                out.computeIfAbsent(d.getIncentiveRecordId(), k -> new ArrayList<>()).add(d);
            }
        }
        return out;
    }

    /** ASHA of a state in incentive.doc.state-ids (default 5). */
    boolean appliesTo(Integer ashaId) {
        if (ashaId == null) {
            return false;
        }
        Integer state = stateByAsha.computeIfAbsent(ashaId, id -> {
            try {
                List<UserServiceRoleDTO> roles = userRepo.getUserRole(id);
                return roles == null || roles.isEmpty() || roles.get(0).getStateId() == null ? -1
                        : roles.get(0).getStateId();
            } catch (RuntimeException e) {
                logger.warn("State of ASHA {} not found: {}", id, e.getMessage());
                return -1;
            }
        });
        return configuredStates().contains(state);
    }

    private Set<Integer> configuredStates() {
        Set<Integer> out = new HashSet<>();
        for (String s : (stateIds == null ? "" : stateIds).split(",")) {
            try {
                if (!s.isBlank()) {
                    out.add(Integer.valueOf(s.trim()));
                }
            } catch (NumberFormatException e) {
                logger.warn("incentive.doc.state-ids has a bad value: {}", s);
            }
        }
        return out;
    }

    private String benName(IncentiveActivityRecord r) {
        if (r.getName() != null && !r.getName().isBlank()) {
            return r.getName().trim();
        }
        if (r.getBenId() == null || r.getBenId() <= 0) {
            return null;
        }
        try {
            for (Object[] row : beneficiaryRepo.findBenNamesByBenIds(List.of(r.getBenId()))) {
                String name = ((row[1] != null ? row[1] : "") + " " + (row[2] != null ? row[2] : "")).trim();
                return name.isEmpty() ? null : name;
            }
        } catch (RuntimeException e) {
            logger.warn("Beneficiary name for incentive {} failed: {}", r.getId(), e.getMessage());
        }
        return null;
    }

    private static boolean same(List<IncentiveActivityDoc> saved, List<IncentiveDocSources.Doc> docs) {
        if (saved.size() != docs.size()) {
            return false;
        }
        for (int i = 0; i < docs.size(); i++) {
            if (!Objects.equals(saved.get(i).getDoc(), docs.get(i).content())
                    || !Objects.equals(saved.get(i).getSourceTable(), docs.get(i).source())) {
                return false;
            }
        }
        return true;
    }
}
