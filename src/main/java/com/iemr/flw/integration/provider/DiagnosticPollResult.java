package com.iemr.flw.integration.provider;

import com.iemr.flw.masterEnum.DiagnosticOrderStatus;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class DiagnosticPollResult {
    private DiagnosticOrderStatus status;
    private String providerOrderId;
    private String resultSummary;
    private String rawResponseJson;
    private List<DiagnosticDocumentAsset> assets;
    private String errorMessage;
    private Boolean tbPresence;
    private Double tbConfidence;
    private Boolean drugResistancePresence;
    // The MDR RIF test's own summary (e.g. "DR TB", "Non DR TB", "Indeterminate"), run on the same
    // order when MTB is positive. Null when no RIF test ran or it isn't finished.
    private String drugResistanceSummary;
    // The MDR RIF test's own status from the vendor (PENDING / COMPLETED / FAILED). Null when there is
    // no RIF test.
    private String drugResistanceStatus;
    // The order's own test's status (MTB / MTB_PLUS component) from the vendor, kept apart from the
    // order status above: an MTB test is COMPLETED while the order stays PENDING for its RIF test.
    // Null when the vendor reported none (X-ray, manual entry) — the result row then works it out.
    private String mainStatus;
    // TrueNat only: the TruelabId the vendor reported for the order's own test (MTB / MTB_PLUS) and for
    // the MDR RIF test. Null for X-ray, manual entry, or when the vendor sent none.
    private String mainDeviceId;
    private String drugResistanceDeviceId;

    public DiagnosticPollResult(DiagnosticOrderStatus status, String providerOrderId, String resultSummary,
                                String rawResponseJson, List<DiagnosticDocumentAsset> assets, String errorMessage,
                                Boolean tbPresence, Double tbConfidence, Boolean drugResistancePresence,
                                String drugResistanceSummary) {
        this(status, providerOrderId, resultSummary, rawResponseJson, assets, errorMessage, tbPresence,
                tbConfidence, drugResistancePresence, drugResistanceSummary, null, null, null, null);
    }

    public DiagnosticPollResult(DiagnosticOrderStatus status, String providerOrderId, String resultSummary,
                                String rawResponseJson, List<DiagnosticDocumentAsset> assets, String errorMessage,
                                Boolean tbPresence, Double tbConfidence, Boolean drugResistancePresence,
                                String drugResistanceSummary, String drugResistanceStatus) {
        this(status, providerOrderId, resultSummary, rawResponseJson, assets, errorMessage, tbPresence,
                tbConfidence, drugResistancePresence, drugResistanceSummary, drugResistanceStatus, null, null, null);
    }
}
