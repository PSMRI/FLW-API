package com.iemr.flw.utils;

import java.util.Locale;
import java.util.Set;

/**
 * Utprerona: which incentive activities are meetings (shown light blue in the app's Incentives
 * section) and which carry a supporting document the ASHA attaches (photos / files kept on the
 * form the incentive comes from), keyed by m_incentive_activity.activity_name.
 */
public final class IncentiveActivityKinds {

    /** Meetings, sammelans and sessions the ASHA attends or holds (no beneficiary). */
    public static final Set<String> MEETINGS = Set.of(
            "VHND_PARTICIPATION", "VHSNC_MEETING", "CLUSTER_MEETING", "MAA_QUARTERLY_MEETING", "FP_SAAS_BAHU");

    /** Activities whose source form keeps a supporting document (photo / file). */
    public static final Set<String> WITH_DOCUMENT = Set.of(
            "VHND_PARTICIPATION", "VHSNC_MEETING", "CLUSTER_MEETING", "MAA_QUARTERLY_MEETING", "FP_SAAS_BAHU",
            "AH_MOBILIZE", "NATIONAL_DEWORMING_DAY", "CHILD_MOBILIZATION_SESSIONS",
            "PULSE_POLIO_SUPPORT", "FILARIASIS_MEDICINE_DISTRIBUTION", "ORS_DISTRIBUTION",
            "MATERNAL_DEATH_REPORT", "CHILD_DEATH_REPORTING", "FP_NP_KIT",
            "FP_ANC_MPA1", "FP_ANC_MPA2", "FP_ANC_MPA3", "FP_ANC_MPA4", "FP_ANC_MPA5",
            "HBYC_QUARTERLY_VISITS", "ANC_REGISTRATION_1ST_TRIM", "FULL_ANC", "EPMSMA_HRP_IDENTIFIED",
            "COMPREHENSIVE_ABORTION_CARE", "FP_PAIUCD", "FP_IUCD", "SNCU_LBW_FOLLOWUP");

    private IncentiveActivityKinds() {
    }

    public static boolean isMeeting(String activityName) {
        if (activityName == null) {
            return false;
        }
        String n = activityName.trim().toUpperCase(Locale.ROOT);
        return MEETINGS.contains(n) || n.contains("MEETING") || n.contains("SAMMELAN");
    }

    public static boolean hasDocument(String activityName) {
        return activityName != null && (WITH_DOCUMENT.contains(activityName.trim().toUpperCase(Locale.ROOT))
                || isMeeting(activityName));
    }
}
