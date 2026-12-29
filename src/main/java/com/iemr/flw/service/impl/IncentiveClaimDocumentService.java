package com.iemr.flw.service.impl;

import com.iemr.flw.domain.iemr.IncentiveActivity;
import com.iemr.flw.domain.iemr.IncentiveActivityRecord;
import com.iemr.flw.dto.iemr.UserServiceRoleDTO;
import com.iemr.flw.repo.identity.BeneficiaryRepo;
import com.iemr.flw.repo.iemr.IncentiveRecordRepo;
import com.iemr.flw.repo.iemr.IncentivesRepo;
import com.iemr.flw.repo.iemr.UserServiceRoleRepo;
import com.iemr.flw.utils.IncentiveActivityKinds;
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
 * kept on the form each incentive came from (see IncentiveDocSources: meeting photos, MDSR / CDR
 * files, MPA file, kit photos, MCP card, ANC file, campaign photos).
 * For ASHA Supervisor, ANM and CHO logins, and for the ASHA herself.
 */
@Service
public class IncentiveClaimDocumentService {

    private static final Logger logger = LoggerFactory.getLogger(IncentiveClaimDocumentService.class);
    private static final Set<String> REVIEWERS = Set.of("ASHA SUPERVISOR", "ANM", "CHO");
    @Autowired
    private IncentiveDocSources docSources;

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
        List<Map<String, Object>> rows = new ArrayList<>();
        for (IncentiveActivityRecord r : records) {
            List<Map<String, Object>> docs = documents(activity.getName(), activity.getGroup(), ashaId, r);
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

    private List<Map<String, Object>> documents(String activityName, String group, Integer ashaId,
            IncentiveActivityRecord r) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (IncentiveDocSources.Doc doc : docSources.find(activityName, group, ashaId, r)) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("documentNo", out.size() + 1);
            d.put("source", doc.source());
            d.put("content", doc.content());
            out.add(d);
        }
        return out;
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

}
