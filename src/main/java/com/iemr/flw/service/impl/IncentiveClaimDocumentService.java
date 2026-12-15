package com.iemr.flw.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.flw.domain.iemr.IncentiveActivity;
import com.iemr.flw.domain.iemr.IncentiveActivityRecord;
import com.iemr.flw.dto.iemr.UserServiceRoleDTO;
import com.iemr.flw.repo.identity.BeneficiaryRepo;
import com.iemr.flw.repo.iemr.IncentiveRecordRepo;
import com.iemr.flw.repo.iemr.IncentivesRepo;
import com.iemr.flw.repo.iemr.UserServiceRoleRepo;
import com.iemr.flw.utils.IncentiveActivityKinds;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.*;

/**
 * Utprerona claim review: for an ASHA's claimed activity in a month, the line list (one row per
 * incentive record, with the beneficiary for beneficiary activities) and the supporting documents
 * kept on the form each incentive came from (meeting photos, MDSR / CDR files, MPA file, kit
 * photos, MCP card, ANC file, campaign photos). Documents are found by ASHA + date for meetings
 * and campaigns and by beneficiary for beneficiary activities.
 * For ASHA Supervisor, ANM and CHO logins, and for the ASHA herself.
 */
@Service
public class IncentiveClaimDocumentService {

    private static final Logger logger = LoggerFactory.getLogger(IncentiveClaimDocumentService.class);
    private static final Set<String> REVIEWERS = Set.of("ASHA SUPERVISOR", "ANM", "CHO");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** One document source: SQL returning document columns; :asha, :day, :ben are bound when used. */
    private record Source(String table, String sql, boolean byBeneficiary) {
    }

    private static final Map<String, List<Source>> SOURCES = new HashMap<>();

    static {
        meeting("VHND_PARTICIPATION", "VHND_form", "image1, image2", "user_id", "STR_TO_DATE(vhnd_date, '%d-%m-%Y')");
        meeting("VHSNC_MEETING", "vhnc_form", "image1, image2", "user_id", "STR_TO_DATE(vhnc_date, '%d-%m-%Y')");
        meeting("CLUSTER_MEETING", "phc_review_meeting", "image1, image2", "user_id",
                "STR_TO_DATE(phc_review_date, '%d-%m-%Y')");
        meeting("AH_MOBILIZE", "ahd_form", "image1, image2", "user_id", "STR_TO_DATE(ahd_date, '%d-%m-%Y')");
        meeting("NATIONAL_DEWORMING_DAY", "deworming_form", "image1, image2", "user_id",
                "STR_TO_DATE(deworming_date, '%d-%m-%Y')");
        meeting("MAA_QUARTERLY_MEETING", "maa_meeting", "meeting_images", "asha_id", "meeting_date");
        meeting("FP_SAAS_BAHU", "sammelan_record", "attachments", "asha_id", "DATE(meeting_date)");
        meeting("CHILD_MOBILIZATION_SESSIONS", "uwin_session_record", "attachments_json", "asha_id", "DATE(`date`)");
        campaign("PULSE_POLIO_SUPPORT", "campaign_pulse_polio", "campaign_photos");
        campaign("FILARIASIS_MEDICINE_DISTRIBUTION", "campaign_filariasis_mda", "mda_photos");
        campaign("ORS_DISTRIBUTION", "campaign_ors", "campaign_photos");
        beneficiary("MATERNAL_DEATH_REPORT", "t_mdsr", "mdsr1_file, mdsr2_file, mdsr_death_cert_file", "ben_id");
        beneficiary("CHILD_DEATH_REPORTING", "t_cdr", "cdr_image_1, cdr_image_2, death_cert_image_1, death_cert_image_2",
                "ben_id");
        beneficiary("FP_NP_KIT", "t_eligible_couple_register", "kit_photo1, kit_photo2", "ben_id");
        for (int i = 1; i <= 5; i++) {
            beneficiary("FP_ANC_MPA" + i, "ELIGIBLE_COUPLE_TRACKING", "mpa_file", "ben_id");
        }
        beneficiary("HBYC_QUARTERLY_VISITS", "t_hbyc_child_visits", "mcp_card_images", "beneficiary_id");
        for (String anc : List.of("ANC_REGISTRATION_1ST_TRIM", "FULL_ANC", "EPMSMA_HRP_IDENTIFIED")) {
            beneficiary(anc, "t_anc_visit", "file_path", "ben_id");
        }
    }

    private static void meeting(String activity, String table, String columns, String ashaColumn, String dayExpr) {
        add(activity, new Source(table, "SELECT " + columns + " FROM db_iemr." + table + " WHERE " + ashaColumn
                + " = :asha AND " + dayExpr + " = :day", false));
    }

    private static void campaign(String activity, String table, String columns) {
        add(activity, new Source(table, "SELECT " + columns + " FROM db_iemr." + table + " WHERE user_id = :asha "
                + "AND start_date <= LAST_DAY(:day) AND end_date >= DATE_FORMAT(:day, '%Y-%m-01')", false));
    }

    private static void beneficiary(String activity, String table, String columns, String benColumn) {
        add(activity, new Source(table, "SELECT " + columns + " FROM db_iemr." + table + " WHERE " + benColumn
                + " = :ben", true));
    }

    private static void add(String activity, Source source) {
        SOURCES.computeIfAbsent(activity, k -> new ArrayList<>()).add(source);
    }

    @PersistenceContext(unitName = "db_iemr")
    private EntityManager em;

    @Autowired
    private IncentiveRecordRepo recordRepo;

    @Autowired
    private IncentivesRepo incentivesRepo;

    @Autowired
    private UserServiceRoleRepo userRepo;

    @Autowired
    private BeneficiaryRepo beneficiaryRepo;

    /**
     * Claimed records of one activity of an ASHA in a month, each with its beneficiary and its
     * documents. withContent=false returns only documentCount per record (to show the View
     * option); incentiveId limits the answer to one record (open / preview that document).
     */
    @Transactional(readOnly = true)
    public Map<String, Object> claimDocuments(Integer callerId, Integer ashaId, Long activityId, Integer month,
            Integer year, Long incentiveId, boolean withContent) {
        if (ashaId == null || activityId == null || month == null || year == null) {
            throw new IllegalArgumentException("userId (ASHA), activityId, month and year are required");
        }
        requireReviewer(callerId, ashaId);
        IncentiveActivity activity = incentivesRepo.findById(activityId)
                .orElseThrow(() -> new IllegalArgumentException("Activity " + activityId + " not found"));

        LocalDate monthStart = LocalDate.of(year, month, 1);
        List<IncentiveActivityRecord> records = recordRepo.findRecordsByAshaAndActivityAndCreatedDateRange(ashaId,
                activityId, Timestamp.valueOf(monthStart.atStartOfDay()),
                Timestamp.valueOf(monthStart.plusMonths(1).atStartOfDay()));
        records.removeIf(r -> !Boolean.TRUE.equals(r.getIsClaimed())
                || (incentiveId != null && !incentiveId.equals(r.getId())));
        records.sort(Comparator.comparing(IncentiveActivityRecord::getStartDate,
                Comparator.nullsLast(Comparator.naturalOrder())));

        Map<Long, String> names = beneficiaryNames(records);
        List<Source> sources = SOURCES.getOrDefault(normalise(activity.getName()), List.of());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (IncentiveActivityRecord r : records) {
            List<Map<String, Object>> docs = documents(sources, ashaId, r);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("incentiveId", r.getId());
            row.put("activityId", activityId);
            row.put("benId", r.getBenId());
            row.put("beneficiaryName", r.getName() != null ? r.getName() : names.getOrDefault(r.getBenId(), ""));
            row.put("date", r.getStartDate() == null ? null : r.getStartDate().toLocalDateTime().toLocalDate().toString());
            row.put("amount", r.getAmount());
            row.put("approvalStatus", r.getApprovalStatus());
            row.put("documentCount", docs.size());
            if (withContent) {
                row.put("documents", docs);
            }
            rows.add(row);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("ashaId", ashaId);
        res.put("activityId", activityId);
        res.put("activityName", activity.getName());
        res.put("activityDec", activity.getDescription());
        res.put("groupName", activity.getGroup());
        res.put("isMeeting", IncentiveActivityKinds.isMeeting(activity.getName()));
        res.put("documentRequired", IncentiveActivityKinds.hasDocument(activity.getName()));
        res.put("month", month);
        res.put("year", year);
        res.put("claimCount", rows.size());
        res.put("records", rows);
        return res;
    }

    private void requireReviewer(Integer callerId, Integer ashaId) {
        if (callerId == null) {
            throw new SecurityException("Login required");
        }
        if (callerId.equals(ashaId)) {
            return;
        }
        List<UserServiceRoleDTO> roles = userRepo.getUserRole(callerId);
        boolean reviewer = roles != null && roles.stream().map(UserServiceRoleDTO::getRoleName)
                .filter(Objects::nonNull).anyMatch(n -> REVIEWERS.contains(n.trim().toUpperCase(Locale.ROOT)));
        if (!reviewer) {
            throw new SecurityException("Only ASHA Supervisor, ANM or CHO can view an ASHA's claim documents");
        }
    }

    private List<Map<String, Object>> documents(List<Source> sources, Integer ashaId, IncentiveActivityRecord r) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Source s : sources) {
            boolean hasBen = r.getBenId() != null && r.getBenId() > 0;
            if (s.byBeneficiary() != hasBen || r.getStartDate() == null && !s.byBeneficiary()) {
                continue;
            }
            try {
                var q = em.createNativeQuery(s.sql());
                if (s.byBeneficiary()) {
                    q.setParameter("ben", r.getBenId());
                } else {
                    q.setParameter("asha", ashaId);
                    q.setParameter("day", java.sql.Date.valueOf(r.getStartDate().toLocalDateTime().toLocalDate()));
                }
                for (Object row : q.getResultList()) {
                    Object[] cols = row instanceof Object[] a ? a : new Object[] { row };
                    for (Object c : cols) {
                        for (String content : split(c)) {
                            Map<String, Object> d = new LinkedHashMap<>();
                            d.put("documentNo", out.size() + 1);
                            d.put("source", s.table());
                            d.put("content", content);
                            out.add(d);
                        }
                    }
                }
            } catch (RuntimeException e) {
                logger.warn("Claim documents from {} failed for incentive {}: {}", s.table(), r.getId(), e.getMessage());
            }
        }
        return out;
    }

    /** A column holds one document (Base64 / path) or a JSON array of them. */
    private static List<String> split(Object value) {
        if (value == null) {
            return List.of();
        }
        String v = value instanceof byte[] b ? new String(b) : value.toString();
        v = v.trim();
        if (v.isEmpty() || "null".equalsIgnoreCase(v) || "[]".equals(v)) {
            return List.of();
        }
        if (v.startsWith("[")) {
            try {
                List<String> list = JSON.readValue(v, new TypeReference<List<String>>() {
                });
                return list.stream().filter(x -> x != null && !x.isBlank()).toList();
            } catch (Exception e) {
                // not a JSON array of strings: return as it is
            }
        }
        return List.of(v);
    }

    private Map<Long, String> beneficiaryNames(List<IncentiveActivityRecord> records) {
        List<Long> ids = records.stream().map(IncentiveActivityRecord::getBenId)
                .filter(id -> id != null && id > 0).distinct().toList();
        Map<Long, String> names = new HashMap<>();
        if (ids.isEmpty()) {
            return names;
        }
        try {
            for (Object[] row : beneficiaryRepo.findBenNamesByBenIds(ids)) {
                names.put(((Number) row[0]).longValue(),
                        ((row[1] != null ? row[1] : "") + " " + (row[2] != null ? row[2] : "")).trim());
            }
        } catch (RuntimeException e) {
            logger.warn("Beneficiary names for claim documents failed: {}", e.getMessage());
        }
        return names;
    }

    private static String normalise(String name) {
        return name == null ? "" : name.trim().toUpperCase(Locale.ROOT);
    }
}
