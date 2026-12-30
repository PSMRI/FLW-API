package com.iemr.flw.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.flw.domain.iemr.IncentiveActivityRecord;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Where the supporting documents of an incentive are kept: for each activity, the form table and
 * its image / file columns. Meetings are found by ASHA + meeting date, campaigns by ASHA + month,
 * beneficiary activities by beneficiary. Used by the claim review and by IncentiveDocService.
 */
@Component
public class IncentiveDocSources {

    private static final Logger logger = LoggerFactory.getLogger(IncentiveDocSources.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * One document source: SQL returning document columns; :asha, :day, :ben are bound when used.
     * group: only for the activity of this m_incentive_activity.group_name (null = any group), for
     * names used by two forms (e.g. ORS_DISTRIBUTION: campaign under ACTIVITY, home visit under
     * CHILD HEALTH, whose form has no photo).
     */
    public record Source(String table, String sql, boolean byBeneficiary, String group) {
    }

    /** One document: the form table it came from and its content (Base64 / path). */
    public record Doc(String source, String content) {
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
        // ORS_DISTRIBUTION of CHILD HEALTH comes from t_ors_distribution, which has no photo
        campaign("ORS_DISTRIBUTION", "campaign_ors", "campaign_photos", "ACTIVITY");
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
        // aborted ANC visit: abortion photos (incentives created from the same t_anc_visit row)
        for (String abortion : List.of("COMPREHENSIVE_ABORTION_CARE", "FP_PAIUCD", "FP_IUCD")) {
            beneficiary(abortion, "t_anc_visit", "abortion_img1, abortion_img2", "ben_id");
        }
        // HBNC 42nd day, baby discharged from SNCU with low birth weight: SNCU discharge summary
        beneficiary("SNCU_LBW_FOLLOWUP", "t_hbnc_visit", "discharge_summary_image", "beneficiary_id");
        // PNC visit: delivery discharge summary images, for the incentives the PNC visit creates (the family
        // planning method chosen at PNC, high-risk postpartum care). FP_MALE_STER / FP_FEMALE_STER / FP_CONDOM
        // also come from the eligible couple forms, which have no image: there the beneficiary's PNC images count.
        for (String pnc : List.of("FP_MALE_STER", "FP_FEMALE_STER", "FP_PPS", "FP_CONDOM", "FP_PPIUCD",
                "HIGH_RISK_POSTPARTUM_CARE", "HIGH_RISK_POSTPARTUM_HEALTH_CHECK")) {
            beneficiary(pnc, "t_pnc_visit", "delivery_discharge_summary_image1, delivery_discharge_summary_image2, "
                    + "delivery_discharge_summary_image3, delivery_discharge_summary_image4", "ben_id");
        }
    }

    private static void meeting(String activity, String table, String columns, String ashaColumn, String dayExpr) {
        add(activity, new Source(table, "SELECT " + columns + " FROM db_iemr." + table + " WHERE " + ashaColumn
                + " = :asha AND " + dayExpr + " = :day", false, null));
    }

    private static void campaign(String activity, String table, String columns) {
        campaign(activity, table, columns, null);
    }

    private static void campaign(String activity, String table, String columns, String group) {
        add(activity, new Source(table, "SELECT " + columns + " FROM db_iemr." + table + " WHERE user_id = :asha "
                + "AND start_date <= LAST_DAY(:day) AND end_date >= DATE_FORMAT(:day, '%Y-%m-01')", false, group));
    }

    private static void beneficiary(String activity, String table, String columns, String benColumn) {
        add(activity, new Source(table, "SELECT " + columns + " FROM db_iemr." + table + " WHERE " + benColumn
                + " = :ben", true, null));
    }

    private static void add(String activity, Source source) {
        SOURCES.computeIfAbsent(activity, k -> new ArrayList<>()).add(source);
    }

    @PersistenceContext(unitName = "db_iemr")
    private EntityManager em;

    /** True when the activity's incentive is backed by an image / file on its form. */
    public boolean hasSources(String activityName) {
        return SOURCES.containsKey(normalise(activityName));
    }

    /** True when the activity of this group is backed by an image / file on its form. */
    public boolean hasSources(String activityName, String group) {
        return !sourcesFor(activityName, group).isEmpty();
    }

    private static List<Source> sourcesFor(String activityName, String group) {
        List<Source> out = new ArrayList<>();
        for (Source s : SOURCES.getOrDefault(normalise(activityName), List.of())) {
            if (s.group() == null || group == null || s.group().equalsIgnoreCase(group.trim())) {
                out.add(s);
            }
        }
        return out;
    }

    /** Activity names (upper case) that have documents. */
    public Set<String> activityNames() {
        return Collections.unmodifiableSet(SOURCES.keySet());
    }

    /** Documents on the form(s) the incentive record came from; empty when none was uploaded. */
    public List<Doc> find(String activityName, Integer ashaId, IncentiveActivityRecord r) {
        return find(activityName, null, ashaId, r);
    }

    /** As find, for the activity of this group (m_incentive_activity.group_name). */
    public List<Doc> find(String activityName, String group, Integer ashaId, IncentiveActivityRecord r) {
        List<Doc> out = new ArrayList<>();
        Integer asha = ashaId != null ? ashaId : r.getAshaId();
        for (Source s : sourcesFor(activityName, group)) {
            boolean hasBen = r.getBenId() != null && r.getBenId() > 0;
            if (s.byBeneficiary() != hasBen || r.getStartDate() == null && !s.byBeneficiary()) {
                continue;
            }
            try {
                var q = em.createNativeQuery(s.sql());
                if (s.byBeneficiary()) {
                    q.setParameter("ben", r.getBenId());
                } else {
                    q.setParameter("asha", asha);
                    q.setParameter("day", java.sql.Date.valueOf(r.getStartDate().toLocalDateTime().toLocalDate()));
                }
                for (Object row : q.getResultList()) {
                    Object[] cols = row instanceof Object[] a ? a : new Object[] { row };
                    for (Object c : cols) {
                        for (String content : split(c)) {
                            out.add(new Doc(s.table(), content));
                        }
                    }
                }
            } catch (RuntimeException e) {
                logger.warn("Incentive documents from {} failed for incentive {}: {}", s.table(), r.getId(),
                        e.getMessage());
            }
        }
        return out;
    }

    /** A column holds one document (Base64 / path) or a JSON array of them. */
    static List<String> split(Object value) {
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

    /** Meeting tables with a participant count: table, ASHA column, meeting day expression. */
    private static final Map<String, String[]> PARTICIPANT_SOURCES = Map.of(
            "FP_SAAS_BAHU", new String[] { "sammelan_record", "asha_id", "DATE(meeting_date)" },
            "MAA_QUARTERLY_MEETING", new String[] { "maa_meeting", "asha_id", "meeting_date" });

    /** True when the activity's claim is a meeting whose participant count is kept. */
    public boolean hasParticipants(String activityName) {
        return PARTICIPANT_SOURCES.containsKey(normalise(activityName));
    }

    /**
     * Participant count of the ASHA's meeting on each day (the day only, not the time). Two meetings
     * on one day: the one with the lowest id, as the claim is created from the first one. Days with
     * no meeting are left out.
     */
    public Map<java.time.LocalDate, Integer> participantsByDay(String activityName, Integer ashaId,
            Collection<java.time.LocalDate> days) {
        Map<java.time.LocalDate, Integer> out = new HashMap<>();
        String[] src = PARTICIPANT_SOURCES.get(normalise(activityName));
        if (src == null || ashaId == null || days == null || days.isEmpty()) {
            return out;
        }
        List<java.sql.Date> sqlDays = new ArrayList<>();
        days.forEach(d -> sqlDays.add(java.sql.Date.valueOf(d)));
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("SELECT " + src[2] + ", participants FROM db_iemr." + src[0]
                + " WHERE " + src[1] + " = :asha AND " + src[2] + " IN (:days) ORDER BY id")
                .setParameter("asha", ashaId).setParameter("days", sqlDays).getResultList();
        for (Object[] r : rows) {
            if (r[0] == null) {
                continue;
            }
            java.time.LocalDate day = r[0] instanceof java.sql.Date ? ((java.sql.Date) r[0]).toLocalDate()
                    : r[0] instanceof java.time.LocalDate ? (java.time.LocalDate) r[0]
                    : java.time.LocalDate.parse(r[0].toString().substring(0, 10));
            if (!out.containsKey(day) && r[1] != null) {
                out.put(day, ((Number) r[1]).intValue());
            }
        }
        return out;
    }

    static String normalise(String name) {
        return name == null ? "" : name.trim().toUpperCase(Locale.ROOT);
    }
}
