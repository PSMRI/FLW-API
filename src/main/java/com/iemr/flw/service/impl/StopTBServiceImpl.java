package com.iemr.flw.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.flw.domain.identity.RMNCHMBeneficiarydetail;
import com.iemr.flw.domain.identity.RMNCHMBeneficiarymapping;
import com.iemr.flw.domain.iemr.BenAnthropometryDetail;
import com.iemr.flw.domain.iemr.BenChiefComplaint;
import com.iemr.flw.domain.iemr.BenFlowStatus;
import com.iemr.flw.domain.iemr.BenPhysicalVitalDetail;
import com.iemr.flw.domain.iemr.BenReferDetails;
import com.iemr.flw.domain.iemr.BenVisitDetail;
import com.iemr.flw.domain.iemr.PhyGeneralExamination;
import com.iemr.flw.domain.iemr.PrescribedDrugDetail;
import com.iemr.flw.domain.iemr.PrescriptionDetail;
import com.iemr.flw.domain.iemr.StopTBDiagnostics;
import com.iemr.flw.domain.iemr.StopTBGeneralExamination;
import com.iemr.flw.domain.iemr.StopTBGeneralOpd;
import com.iemr.flw.domain.iemr.TBScreening;
import com.iemr.flw.repo.identity.BeneficiaryRepo;
import com.iemr.flw.repo.iemr.BenAnthropometryRepo;
import com.iemr.flw.repo.iemr.BenChiefComplaintRepo;
import com.iemr.flw.repo.iemr.BenFlowStatusRepo;
import com.iemr.flw.repo.iemr.BenPhysicalVitalRepo;
import com.iemr.flw.repo.iemr.BenReferDetailsRepo;
import com.iemr.flw.repo.iemr.BenVisitDetailsRepo;
import com.iemr.flw.repo.iemr.PhyGeneralExaminationRepo;
import com.iemr.flw.repo.iemr.PrescribedDrugDetailRepo;
import com.iemr.flw.repo.iemr.PrescriptionDetailRepo;
import com.iemr.flw.repo.iemr.StopTBDiagnosticsRepo;
import com.iemr.flw.repo.iemr.StopTBGeneralExaminationRepo;
import com.iemr.flw.repo.iemr.StopTBGeneralOpdRepo;
import com.iemr.flw.repo.iemr.TBScreeningRepo;
import com.iemr.flw.service.CampConfigService;
import com.iemr.flw.service.StopTBPrescriptionService;
import com.iemr.flw.service.StopTBService;
import com.iemr.flw.service.TBStopVisitService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.*;

@Service
public class StopTBServiceImpl implements StopTBService {

    private final Logger logger = LoggerFactory.getLogger(StopTBServiceImpl.class);

    @Autowired
    private CampConfigService campConfigService;

    @Autowired
    private StopTBPrescriptionService stopTBPrescriptionService;

    @Autowired
    private BenFlowStatusRepo benFlowStatusRepo;

    @Autowired
    private BeneficiaryRepo beneficiaryRepo;

    @Autowired
    private StopTBGeneralExaminationRepo generalExaminationRepo;

    @Autowired
    private TBScreeningRepo tbScreeningRepo;

    @Autowired
    private StopTBGeneralOpdRepo generalOpdRepo;

    @Autowired
    private StopTBDiagnosticsRepo diagnosticsRepo;

    @Autowired
    private TBStopVisitService tbStopVisitService;

    @Autowired
    private BenVisitDetailsRepo benVisitDetailsRepo;

    @Autowired
    private StopTBReferralOrderService referralOrderService;

    @Autowired
    private BenAnthropometryRepo benAnthropometryRepo;

    @Autowired
    private BenPhysicalVitalRepo benPhysicalVitalRepo;

    @Autowired
    private PhyGeneralExaminationRepo phyGeneralExaminationRepo;

    @Autowired
    private BenChiefComplaintRepo benChiefComplaintRepo;

    @Autowired
    private PrescriptionDetailRepo prescriptionDetailRepo;

    @Autowired
    private PrescribedDrugDetailRepo prescribedDrugDetailRepo;

    @Autowired
    private BenReferDetailsRepo benReferDetailsRepo;

    // ── Nurse: General Examination ────────────────────────────────────────────

    @Override
    @Transactional
    public List<Map<String, Object>> saveGeneralExamination(List<Map<String, Object>> dataList) throws Exception {
        List<Map<String, Object>> results = new ArrayList<>();
        Integer vanID = campConfigService.getVanID();
        Integer parkingPlaceID = campConfigService.getParkingPlaceID();
        for (Map<String, Object> data : dataList) {
            Long beneficiaryRegID = getLong(data, "beneficiaryRegID");
            if (beneficiaryRegID == null) throw new Exception("beneficiaryRegID is required");

            Integer providerServiceMapID = getInt(data, "providerServiceMapID");
            String createdBy = getString(data, "createdBy");
            BenVisitDetail visit = tbStopVisitService.getOrCreateVisitForToday(beneficiaryRegID, providerServiceMapID,
                    createdBy, vanID, parkingPlaceID);

            StopTBGeneralExamination exam = generalExaminationRepo.findByBeneficiaryRegIDAndVisitCode(beneficiaryRegID, visit.getVisitCode());
            if (exam == null) exam = new StopTBGeneralExamination();
            boolean isNew = exam.getId() == null;

            exam.setBeneficiaryRegID(beneficiaryRegID);
            exam.setVisitCode(visit.getVisitCode());
            exam.setBenVisitID(visit.getBenVisitId());
            exam.setProviderServiceMapID(providerServiceMapID);
            exam.setPulseRate(getInt(data, "pulseRate"));
            exam.setSystolicBP(getInt(data, "systolicBP"));
            exam.setDiastolicBP(getInt(data, "diastolicBP"));
            exam.setRandomBloodSugar(getDouble(data, "randomBloodSugar"));
            exam.setPallorId(getInt(data, "pallorId"));
            exam.setPallor(getString(data, "pallor"));
            exam.setIcterusId(getInt(data, "icterusId"));
            exam.setIcterus(getString(data, "icterus"));
            exam.setLymphadenopathyId(getInt(data, "lymphadenopathyId"));
            exam.setLymphadenopathy(getString(data, "lymphadenopathy"));
            exam.setOedemaId(getInt(data, "oedemaId"));
            exam.setOedema(getString(data, "oedema"));
            exam.setCyanosisId(getInt(data, "cyanosisId"));
            exam.setCyanosis(getString(data, "cyanosis"));
            exam.setClubbingId(getInt(data, "clubbingId"));
            exam.setClubbing(getString(data, "clubbing"));
            exam.setKeyPopulationRiskFactorIds(toJsonString(data.get("keyPopulationRiskFactorIds")));
            exam.setKeyPopulationRiskFactors(toJsonString(data.get("keyPopulationRiskFactors")));
            exam.setHivStatusId(getInt(data, "hivStatusId"));
            exam.setHivStatus(getString(data, "hivStatus"));
            exam.setCreatedBy(getString(data, "createdBy"));
            exam.setModifiedBy(getString(data, "createdBy"));
            exam.setDeleted(false);
            exam.setReferralToHWCNeeded(getBool(data, "referralToHWCNeeded"));
            if (exam.getVanID() == null && vanID != null) { exam.setVanID(vanID); exam.setParkingPlaceID(parkingPlaceID); }
            exam.setProcessed("N");

            generalExaminationRepo.save(exam);
            if (isNew) {
                generalExaminationRepo.updateVanSerialNo(exam.getId());
                dualWriteExamToStandardTables(exam, beneficiaryRegID, visit, createdBy, vanID, parkingPlaceID);
            }

            Map<String, Object> result = new HashMap<>();
            result.put("beneficiaryRegID", beneficiaryRegID);
            result.put("visitCode", visit.getVisitCode());
            result.put("referralToHWCNeeded", exam.getReferralToHWCNeeded());
            results.add(result);
        }
        return results;
    }

    private boolean calculateReferralNeeded(StopTBGeneralExamination e) {
        if (e.getPulseRate() != null && (e.getPulseRate() < 60 || e.getPulseRate() > 90)) return true;
        if (e.getSystolicBP() != null && (e.getSystolicBP() >= 140 || e.getSystolicBP() < 90)) return true;
        if (e.getDiastolicBP() != null && (e.getDiastolicBP() >= 90 || e.getDiastolicBP() < 60)) return true;
        if (e.getRandomBloodSugar() != null && e.getRandomBloodSugar() >= 100) return true;
        return false;
    }

    @Override
    public Map<String, Object> getAllGeneralExaminations(Integer providerServiceMapID, Integer villageID) throws Exception {
        List<StopTBGeneralExamination> list = (villageID != null)
                ? generalExaminationRepo.findAllByProviderServiceMapIDAndVillageID(providerServiceMapID, villageID)
                : generalExaminationRepo.findAllByProviderServiceMapID(providerServiceMapID);
        List<Map<String, Object>> items = new ArrayList<>();
        for (StopTBGeneralExamination e : list) items.add(examToMap(e));
        Map<String, Object> result = new HashMap<>();
        result.put("data", items);
        result.put("count", items.size());
        return result;
    }

    private Map<String, Object> examToMap(StopTBGeneralExamination e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("beneficiaryRegID", e.getBeneficiaryRegID());
        m.put("visitCode", e.getVisitCode());
        m.put("providerServiceMapID", e.getProviderServiceMapID());
        m.put("pulseRate", e.getPulseRate());
        m.put("systolicBP", e.getSystolicBP());
        m.put("diastolicBP", e.getDiastolicBP());
        m.put("randomBloodSugar", e.getRandomBloodSugar());
        m.put("pallorId", e.getPallorId());
        m.put("pallor", e.getPallor());
        m.put("icterusId", e.getIcterusId());
        m.put("icterus", e.getIcterus());
        m.put("lymphadenopathyId", e.getLymphadenopathyId());
        m.put("lymphadenopathy", e.getLymphadenopathy());
        m.put("oedemaId", e.getOedemaId());
        m.put("oedema", e.getOedema());
        m.put("cyanosisId", e.getCyanosisId());
        m.put("cyanosis", e.getCyanosis());
        m.put("clubbingId", e.getClubbingId());
        m.put("clubbing", e.getClubbing());
        m.put("keyPopulationRiskFactorIds", e.getKeyPopulationRiskFactorIds());
        m.put("keyPopulationRiskFactors", e.getKeyPopulationRiskFactors());
        m.put("hivStatusId", e.getHivStatusId());
        m.put("hivStatus", e.getHivStatus());
        m.put("referralToHWCNeeded", e.getReferralToHWCNeeded());
        m.put("createdBy", e.getCreatedBy());
        m.put("createdDate", e.getCreatedDate());
        m.put("updateDate", e.getLastModDate());
        m.put("updatedBy", e.getModifiedBy());
        return m;
    }

    // ── Nurse: TB Screening ───────────────────────────────────────────────────

    @Override
    @Transactional
    public List<Map<String, Object>> saveNurseTBScreening(List<Map<String, Object>> dataList) throws Exception {
        List<Map<String, Object>> results = new ArrayList<>();
        List<StopTBReferralOrderService.Referral> referrals = new ArrayList<>();
        Integer vanID = campConfigService.getVanID();
        Integer parkingPlaceID = campConfigService.getParkingPlaceID();
        for (Map<String, Object> data : dataList) {
            Long beneficiaryRegID = getLong(data, "beneficiaryRegID");
            if (beneficiaryRegID == null) throw new Exception("beneficiaryRegID is required");

            Integer providerServiceMapID = getInt(data, "providerServiceMapID");
            String createdBy = getString(data, "createdBy");

            // STOP-798: the TBMJA app re-sends saved screenings (auto-tagging, lost replies). For it,
            // find the screening it already has instead of creating a new visit and a duplicate row.
            // Other apps don't send fromTBMJA and keep the existing beneficiary + today's visit logic.
            boolean fromTBMJA = Boolean.TRUE.equals(getBool(data, "fromTBMJA"));
            Long visitCode = null;
            if (fromTBMJA) {
                visitCode = findTBMJAVisitCode(beneficiaryRegID, getLong(data, "visitCode"),
                        getTimestamp(data, "visitDate"));
            }
            if (visitCode == null) {
                BenVisitDetail visit = tbStopVisitService.getOrCreateVisitForToday(beneficiaryRegID,
                        providerServiceMapID, createdBy, vanID, parkingPlaceID);
                visitCode = visit.getVisitCode();
            }

            TBScreening screening;
            if (fromTBMJA) {
                screening = findOldestScreening(beneficiaryRegID, visitCode);
            } else {
                screening = tbScreeningRepo.findByBenRegIDAndVisitCode(beneficiaryRegID, visitCode);
            }
            if (screening == null) screening = new TBScreening();
            boolean isNew = screening.getId() == null;

            screening.setBenRegID(beneficiaryRegID);
            screening.setVisitCode(visitCode);
            screening.setProviderServiceMapID(providerServiceMapID);
            screening.setCoughMoreThan2Weeks(getBool(data, "coughMoreThan2Weeks"));
            screening.setBloodInSputum(getBool(data, "bloodInSputum"));
            screening.setFeverMoreThan2Weeks(getBool(data, "feverMoreThan2Weeks"));
            screening.setLossOfWeight(getBool(data, "lossOfWeight"));
            screening.setNightSweats(getBool(data, "nightSweats"));
            Boolean historyOfTb = getBool(data, "historyOfTb");
            screening.setHistoryOfTb(historyOfTb);
            // Treatment completion duration only applies to a past TB history; older app versions don't send it.
            boolean keepDuration = Boolean.TRUE.equals(historyOfTb);
            screening.setTbTreatmentCompletionDuration(keepDuration ? getInt(data, "tbTreatmentCompletionDuration") : null);
            String durationUnit = getString(data, "tbTreatmentCompletionDurationUnit");
            screening.setTbTreatmentCompletionDurationUnit(keepDuration && durationUnit != null && !durationUnit.isBlank()
                    ? durationUnit.trim() : null);
            screening.setTakingAntiTBDrugs(getBool(data, "takingAntiTBDrugs"));
            screening.setFamilySufferingFromTB(getBool(data, "familySufferingFromTB"));
            screening.setRiseOfFever(getBool(data, "riseOfFever"));
            screening.setLossOfAppetite(getBool(data, "lossOfAppetite"));
            screening.setContactWithTBPatient(getBool(data, "contactWithTBPatient"));
            screening.setKeyPopulationRiskFactorIds(toJsonString(data.get("keyPopulationRiskFactorIds")));
            screening.setKeyPopulationRiskFactors(toJsonString(data.get("keyPopulationRiskFactors")));
            screening.setHivStatusId(getInt(data, "hivStatusId"));
            screening.setHivStatus(getString(data, "hivStatus"));
            screening.setChestPain(getBool(data, "chestPain"));
            screening.setShortnessOfBreath(getBool(data, "shortnessOfBreath"));
            screening.setFatigue(getBool(data, "fatigue"));
            screening.setFailureToGainWeight(getBool(data, "failureToGainWeightInChildren"));
            screening.setDecreasedActivityOrPlayfulness(getBool(data, "decreasedActivityOrPlayfulnessInChildren"));
            Boolean otherSymptoms = getBool(data, "otherSymptoms");
            screening.setOthers(otherSymptoms);
            // Details are only kept when "Others" = Yes; older app versions don't send them.
            screening.setOtherSymptomsDetails(Boolean.TRUE.equals(otherSymptoms)
                    ? normalizeOtherSymptomsDetails(getString(data, "otherSymptomsDetails"))
                    : null);
            // STOP-925: EPTB symptoms, only kept when "Others" = Yes; JSON array stored as sent, like keyPopulationRiskFactors.
            screening.setEptbSymptoms(Boolean.TRUE.equals(otherSymptoms)
                    ? toJsonString(data.get("eptbSymptoms"))
                    : null);

            String symptomaticInput = getString(data, "symptomatic");
            if ("Yes".equalsIgnoreCase(symptomaticInput)) {
                screening.setSympotomatic(null);
                screening.setAsymptomatic("Yes");
            } else if ("No".equalsIgnoreCase(symptomaticInput)) {
                screening.setSympotomatic("Yes");
                screening.setAsymptomatic(null);
            } else {
                screening.setSympotomatic(null);
                screening.setAsymptomatic(null);
            }
            screening.setReferredForDigitalChestXray(getBool(data, "referredForDigitalChestXray"));
            screening.setReferredForSputumCollection(getBool(data, "referredForSputumCollection"));
            screening.setSputumSampleSubmittedAt(getString(data, "sputumSampleSubmittedAt"));
            screening.setRecommendedForTruenat(getBool(data, "recommendedForTruenat"));
            screening.setRecommendedForLiquidCulture(getBool(data, "recommendedForLiquidCulture"));
            screening.setTestDenialReasons(getString(data, "testDenialReasons"));
            screening.setModifiedBy(getString(data, "createdBy"));
            // PRD: date is user-provided, mandatory, not editable once submitted
            if (screening.getVisitDate() == null) {
                Timestamp provided = getTimestamp(data, "visitDate");
                screening.setVisitDate(provided != null ? provided : new Timestamp(System.currentTimeMillis()));
            }
            // created_date/created_by — gated on isNew so a later re-save doesn't overwrite the
            // true creation time/author (previously createdBy was set unconditionally on every
            // save, and createdDate was never set at all).
            if (isNew) {
                screening.setCreatedBy(getString(data, "createdBy"));
                screening.setCreatedDate(screening.getVisitDate());
            }
            if (screening.getVanID() == null && vanID != null) { screening.setVanID(vanID); screening.setParkingPlaceID(parkingPlaceID); }
            screening.setProcessed("N");

            tbScreeningRepo.save(screening);
            if (isNew) tbScreeningRepo.updateVanSerialNo(screening.getId());
            referrals.add(new StopTBReferralOrderService.Referral(beneficiaryRegID,
                    Boolean.TRUE.equals(screening.getReferredForDigitalChestXray()),
                    Boolean.TRUE.equals(screening.getReferredForSputumCollection())));

            Map<String, Object> result = new HashMap<>();
            result.put("beneficiaryRegID", beneficiaryRegID);
            result.put("visitCode", visitCode);
            results.add(result);
        }
        // The hub, not the tablet, places the X-ray / TrueNat orders the screening refers for.
        referralOrderService.createAfterCommit(referrals);
        return results;
    }

    /**
     * STOP-798, TBMJA flow only. Finds the visit an existing screening belongs to, or null when the
     * screening is new and the caller should use today's visit.
     * 1. The app sent the visitCode it got back on the first save: use it, if it is still a live
     *    Stop TB visit of this beneficiary.
     * 2. No usable visitCode (first reply was lost, old data, visit removed by cleanup): use the
     *    visit of this beneficiary's screening on the same user-entered visit date.
     */
    private Long findTBMJAVisitCode(Long beneficiaryRegID, Long requestVisitCode, Timestamp visitDate) {
        if (requestVisitCode != null) {
            Long matchingVisits = benVisitDetailsRepo.countStopTBVisitByVisitCode(beneficiaryRegID, requestVisitCode);
            if (matchingVisits != null && matchingVisits > 0) {
                return requestVisitCode;
            }
            logger.warn("TB screening: visitCode {} is not a live Stop TB visit of beneficiary {}; matching by visit date",
                    requestVisitCode, beneficiaryRegID);
        }

        if (visitDate == null) {
            return null;
        }
        LocalDate day = visitDate.toLocalDateTime().toLocalDate();
        Timestamp dayStart = Timestamp.valueOf(day.atStartOfDay());
        Timestamp dayEnd = Timestamp.valueOf(day.plusDays(1).atStartOfDay());
        List<TBScreening> sameDay = tbScreeningRepo.findAllByBenRegIDAndVisitDay(beneficiaryRegID, dayStart, dayEnd);
        if (sameDay.isEmpty()) {
            return null;
        }
        return sameDay.get(0).getVisitCode();
    }

    /** STOP-798: the first screening of this visit, or null. Never fails on an already-duplicated visit. */
    private TBScreening findOldestScreening(Long beneficiaryRegID, Long visitCode) {
        List<TBScreening> screenings = tbScreeningRepo.findAllByBenRegIDAndVisitCode(beneficiaryRegID, visitCode);
        if (screenings.isEmpty()) {
            return null;
        }
        return screenings.get(0);
    }

    @Override
    public Map<String, Object> getAllNurseTBScreenings(Integer providerServiceMapID, Integer villageID) throws Exception {
        List<TBScreening> list = (villageID != null)
                ? tbScreeningRepo.findAllByProviderServiceMapIDAndVillageID(providerServiceMapID, villageID)
                : tbScreeningRepo.findAllByProviderServiceMapID(providerServiceMapID);
        List<Map<String, Object>> items = new ArrayList<>();
        for (TBScreening s : list) items.add(screeningToMap(s));
        Map<String, Object> result = new HashMap<>();
        result.put("data", items);
        result.put("count", items.size());
        return result;
    }

    private Map<String, Object> screeningToMap(TBScreening s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("beneficiaryRegID", s.getBenRegID());
        m.put("visitCode", s.getVisitCode());
        m.put("providerServiceMapID", s.getProviderServiceMapID());
        m.put("coughMoreThan2Weeks", s.getCoughMoreThan2Weeks());
        m.put("bloodInSputum", s.getBloodInSputum());
        m.put("feverMoreThan2Weeks", s.getFeverMoreThan2Weeks());
        m.put("lossOfWeight", s.getLossOfWeight());
        m.put("nightSweats", s.getNightSweats());
        m.put("historyOfTb", s.getHistoryOfTb());
        m.put("tbTreatmentCompletionDuration", s.getTbTreatmentCompletionDuration());
        m.put("tbTreatmentCompletionDurationUnit", s.getTbTreatmentCompletionDurationUnit());
        m.put("takingAntiTBDrugs", s.getTakingAntiTBDrugs());
        m.put("familySufferingFromTB", s.getFamilySufferingFromTB());
        m.put("riseOfFever", s.getRiseOfFever());
        m.put("lossOfAppetite", s.getLossOfAppetite());
        m.put("contactWithTBPatient", s.getContactWithTBPatient());
        m.put("keyPopulationRiskFactorIds", s.getKeyPopulationRiskFactorIds());
        m.put("keyPopulationRiskFactors", s.getKeyPopulationRiskFactors());
        m.put("hivStatusId", s.getHivStatusId());
        m.put("hivStatus", s.getHivStatus());
        if ("Yes".equalsIgnoreCase(s.getAsymptomatic())) {
            m.put("symptomatic", "Yes");
        } else if ("Yes".equalsIgnoreCase(s.getSympotomatic())) {
            m.put("symptomatic", "No");
        } else {
            m.put("symptomatic", null);
        }
        m.put("referredForDigitalChestXray", s.getReferredForDigitalChestXray());
        m.put("referredForSputumCollection", s.getReferredForSputumCollection());
        m.put("sputumSampleSubmittedAt", s.getSputumSampleSubmittedAt());
        m.put("recommendedForTruenat", s.getRecommendedForTruenat());
        m.put("recommendedForLiquidCulture", s.getRecommendedForLiquidCulture());
        m.put("testDenialReasons", s.getTestDenialReasons());
        m.put("createdBy", s.getCreatedBy());
        m.put("visitDate", s.getVisitDate());
        m.put("updateDate", s.getLastModDate());
        m.put("updatedBy", s.getModifiedBy());
        m.put("chestPain", s.getChestPain());
        m.put("shortnessOfBreath", s.getShortnessOfBreath());
        m.put("fatigue", s.getFatigue());
        m.put("failureToGainWeightInChildren", s.getFailureToGainWeight());
        m.put("decreasedActivityOrPlayfulnessInChildren", s.getDecreasedActivityOrPlayfulness());
        m.put("otherSymptoms", s.getOthers());
        m.put("otherSymptomsDetails", s.getOtherSymptomsDetails());
        m.put("eptbSymptoms", s.getEptbSymptoms());
        return m;
    }

    // ── Nurse: General OPD ────────────────────────────────────────────────────

    // Whole list is one transaction: any failure (incl. insufficient stock) rolls back every record.
    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> saveGeneralOpd(List<Map<String, Object>> dataList) throws Exception {
        List<Map<String, Object>> results = new ArrayList<>();
        Integer parkingPlaceID = campConfigService.getParkingPlaceID();
        for (Map<String, Object> data : dataList) {
            Long beneficiaryRegID = getLong(data, "beneficiaryRegID");
            if (beneficiaryRegID == null) throw new Exception("beneficiaryRegID is required");
            Integer vanID = campConfigService.resolveVanID(getInt(data, "vanID"));

            Integer providerServiceMapID = getInt(data, "providerServiceMapID");
            String createdBy = getString(data, "createdBy");

            // New payload (chiefComplaints[] / prescription.drugs[]): AMRIT standard tables only, with dispensing.
            // tb_stoptb_general_opd is not written; getAll and the Nikshay export read the standard tables.
            Map<String, Object> prescription = data.get("prescription") instanceof Map
                    ? (Map<String, Object>) data.get("prescription") : null;

            if (data.get("chiefComplaints") instanceof List || prescription != null) {

                if (providerServiceMapID == null)
                    throw new Exception("providerServiceMapID is required");

                if (createdBy == null || createdBy.isBlank())
                    throw new Exception("createdBy is required");

                String submissionId = getString(data, "submissionId");

                // Check previous submission
                Map<String, Object> previous =
                        stopTBPrescriptionService.findPreviousSubmission(
                                beneficiaryRegID, submissionId);

                if (previous != null) {
                    results.add(previous);
                    continue;
                }

                // Check unchanged OPD
                Optional<Map<String, Object>> unchanged =
                        stopTBPrescriptionService.findUnchangedOpd(
                                beneficiaryRegID,
                                providerServiceMapID,
                                toMapList(data.get("chiefComplaints")),
                                prescription);

                // Drug status (Drug Given / Rejected / Not Available) is sent with every complaint. It is kept
                // in tb_stoptb_general_opd by visitCode and returned in getAll / the changes feed.
                String drugStatus = getString(data, "drugStatus");
                drugStatus = drugStatus == null || drugStatus.isBlank() ? null : drugStatus.trim();

                // STOP-855: a re-sent OPD that is unchanged writes nothing and makes no visit for today. Only a
                // changed drug status is saved, on the visit that holds that OPD (the latest one).
                if (unchanged.isPresent()) {
                    Map<String, Object> same = unchanged.get();
                    Object code = same.get("visitCode");
                    if (drugStatus != null && code instanceof Number) {
                        Long visitCode = ((Number) code).longValue();
                        saveDrugStatus(beneficiaryRegID, visitCode,
                                stopTBPrescriptionService.benVisitIdOf(beneficiaryRegID, visitCode),
                                providerServiceMapID, drugStatus, createdBy, vanID, parkingPlaceID);
                        same = new LinkedHashMap<>(same);
                        same.put("drugStatus", drugStatus);
                    }
                    results.add(same);
                    continue;
                }

                BenVisitDetail visit =
                        tbStopVisitService.getOrCreateVisitForToday(
                                beneficiaryRegID,
                                providerServiceMapID,
                                createdBy,
                                vanID,
                                parkingPlaceID);

                Map<String, Object> result = new LinkedHashMap<>();
                result.put("beneficiaryRegID", beneficiaryRegID);
                result.put("visitCode", visit.getVisitCode());

                stopTBPrescriptionService.saveChiefComplaints(
                        toMapList(data.get("chiefComplaints")),
                        beneficiaryRegID,
                        visit,
                        createdBy,
                        vanID,
                        parkingPlaceID);

                if (prescription != null) {
                    result.putAll(
                            stopTBPrescriptionService.prescribeAndDispense(
                                    prescription,
                                    beneficiaryRegID,
                                    visit,
                                    submissionId,
                                    createdBy,
                                    vanID,
                                    parkingPlaceID));
                }

                if (drugStatus != null) {
                    saveDrugStatus(beneficiaryRegID, visit.getVisitCode(), visit.getBenVisitId(), providerServiceMapID,
                            drugStatus, createdBy, vanID, parkingPlaceID);
                    result.put("drugStatus", drugStatus);
                }

                results.add(result);
                continue;
            }


            // Old app payload (free-text chiefComplaint / medication): unchanged behaviour.
            BenVisitDetail visit = tbStopVisitService.getOrCreateVisitForToday(beneficiaryRegID, providerServiceMapID,
                    createdBy, vanID, parkingPlaceID);

            StopTBGeneralOpd opd = generalOpdRepo.findByBenRegIDAndVisitCode(beneficiaryRegID, visit.getVisitCode());
            if (opd == null) opd = new StopTBGeneralOpd();
            boolean isNew = opd.getId() == null;

            opd.setBenRegID(beneficiaryRegID);
            opd.setVisitCode(visit.getVisitCode());
            opd.setBenVisitID(visit.getBenVisitId());
            opd.setProviderServiceMapID(providerServiceMapID);
            opd.setChiefComplaint(toJsonString(data.get("chiefComplaint")));
            opd.setMedication(getString(data, "medication"));
            opd.setDosage(getString(data, "dosage"));
            opd.setFrequency(getString(data, "frequency"));
            opd.setDuration(getString(data, "duration"));
            opd.setNotes(getString(data, "notes"));
            opd.setCreatedBy(getString(data, "createdBy"));
            opd.setModifiedBy(getString(data, "createdBy"));
            opd.setDrugStatus(getString(data, "drugStatus"));
            opd.setDeleted(false);
            if (opd.getVanID() == null && vanID != null) { opd.setVanID(vanID); opd.setParkingPlaceID(parkingPlaceID); }
            opd.setProcessed("N");

            generalOpdRepo.save(opd);
            if (isNew) {
                generalOpdRepo.updateVanSerialNo(opd.getId());
                dualWriteOpdToStandardTables(opd, beneficiaryRegID, visit, createdBy, vanID, parkingPlaceID);
            }

            Map<String, Object> result = new HashMap<>();
            result.put("beneficiaryRegID", beneficiaryRegID);
            result.put("visitCode", visit.getVisitCode());
            results.add(result);
        }
        return results;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> toMapList(Object v) {
        return v instanceof List ? (List<Map<String, Object>>) v : null;
    }

    /**
     * Drug status of an OPD visit, kept in tb_stoptb_general_opd (one row per visitCode). A new row gets the
     * van fields and vanSerialNo for central sync, as every other row of the table. The same status again
     * writes nothing (STOP-855 re-sends). Returns true when something was saved.
     */
    private boolean saveDrugStatus(Long beneficiaryRegID, Long visitCode, Long benVisitID, Integer providerServiceMapID,
            String drugStatus, String createdBy, Integer vanID, Integer parkingPlaceID) {
        StopTBGeneralOpd opd = generalOpdRepo.findByBenRegIDAndVisitCode(beneficiaryRegID, visitCode);
        if (opd != null && opd.getDrugStatus() != null && drugStatus.equalsIgnoreCase(opd.getDrugStatus().trim())) {
            return false;
        }
        boolean isNew = opd == null;
        if (isNew) {
            opd = new StopTBGeneralOpd();
            opd.setBenRegID(beneficiaryRegID);
            opd.setVisitCode(visitCode);
            opd.setProviderServiceMapID(providerServiceMapID);
            opd.setCreatedBy(createdBy);
            opd.setDeleted(false);
        }
        if (opd.getBenVisitID() == null) opd.setBenVisitID(benVisitID);
        if (opd.getVanID() == null && vanID != null) {
            opd.setVanID(vanID);
            opd.setParkingPlaceID(parkingPlaceID);
        }
        opd.setDrugStatus(drugStatus);
        opd.setModifiedBy(createdBy);
        opd.setProcessed("N");
        generalOpdRepo.save(opd);
        if (isNew) generalOpdRepo.updateVanSerialNo(opd.getId());
        // the app holds the visit as an opd_visit record: send it again through the changes feed
        stopTBPrescriptionService.touchVisit(beneficiaryRegID, visitCode);
        return true;
    }

    /** A row that holds only a drug status (the OPD itself is in the standard tables): never an OPD record. */
    private static boolean isStatusOnly(StopTBGeneralOpd o) {
        return isBlankText(o.getChiefComplaint()) && isBlankText(o.getMedication()) && isBlankText(o.getNotes());
    }

    private static boolean isBlankText(String v) {
        return v == null || v.isBlank() || "null".equalsIgnoreCase(v.trim()) || "[]".equals(v.trim());
    }

    // Standard tables first (visits saved with the new payload); for older visits, which exist only in
    // tb_stoptb_general_opd, fall back to that table. Same response fields either way.
    @Override
    public Map<String, Object> getAllGeneralOpd(Integer providerServiceMapID, Integer villageID) throws Exception {
        List<Map<String, Object>> items = stopTBPrescriptionService.getStandardOpdRecords(providerServiceMapID, villageID);
        Set<Long> standardVisitCodes = new HashSet<>();
        for (Map<String, Object> item : items) standardVisitCodes.add((Long) item.get("visitCode"));

        List<StopTBGeneralOpd> list = (villageID != null)
                ? generalOpdRepo.findAllByProviderServiceMapIDAndVillageID(providerServiceMapID, villageID)
                : generalOpdRepo.findAllByProviderServiceMapID(providerServiceMapID);
        for (StopTBGeneralOpd o : list) {
            if (isStatusOnly(o)) continue;
            if (o.getVisitCode() == null || !standardVisitCodes.contains(o.getVisitCode())) items.add(opdToMap(o));
        }
        items.sort((a, b) -> {
            Date da = (Date) a.get("createdDate"), db = (Date) b.get("createdDate");
            if (da == null || db == null) return da == null ? (db == null ? 0 : 1) : -1;
            return db.compareTo(da);
        });
        Map<String, Object> result = new HashMap<>();
        result.put("data", items);
        result.put("count", items.size());
        return result;
    }

    private Map<String, Object> opdToMap(StopTBGeneralOpd o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("beneficiaryRegID", o.getBenRegID());
        m.put("visitCode", o.getVisitCode());
        m.put("providerServiceMapID", o.getProviderServiceMapID());
        m.put("chiefComplaint", o.getChiefComplaint());
        m.put("medication", o.getMedication());
        m.put("dosage", o.getDosage());
        m.put("frequency", o.getFrequency());
        m.put("duration", o.getDuration());
        m.put("drugs", Collections.emptyList()); // old free-text records have no per-drug details
        m.put("notes", o.getNotes());
        m.put("createdBy", o.getCreatedBy());
        m.put("createdDate", o.getCreatedDate());
        m.put("updateDate", o.getLastModDate());
        m.put("updatedBy", o.getModifiedBy());
        m.put("drugStatus",o.getDrugStatus());
        return m;

    }

    // ── Nurse: Diagnostics ────────────────────────────────────────────────────

    @Override
    @Transactional
    public List<Map<String, Object>> saveDiagnostics(List<Map<String, Object>> dataList) throws Exception {
        List<Map<String, Object>> results = new ArrayList<>();
        Integer vanID = campConfigService.getVanID();
        Integer parkingPlaceID = campConfigService.getParkingPlaceID();
        for (Map<String, Object> data : dataList) {
            Long benRegID = getLong(data, "benRegID");
            if (benRegID == null) throw new Exception("benRegID is required");

            StopTBDiagnostics diag = diagnosticsRepo.findByBenRegID(benRegID);
            if (diag == null) diag = new StopTBDiagnostics();
            boolean isNew = diag.getId() == null;

            diag.setBenRegID(benRegID);
            diag.setProviderServiceMapID(getInt(data, "providerServiceMapID"));

            // PRD: date is user-provided, not editable once submitted
            if (diag.getVisitDate() == null) {
                Timestamp provided = getTimestamp(data, "visitDate");
                diag.setVisitDate(provided != null ? provided : new Timestamp(System.currentTimeMillis()));
            }

            diag.setNikshayId(getString(data, "nikshayId"));

            diag.setIsReferredForDigitalChestXray(getBool(data, "isReferredForDigitalChestXray"));
            diag.setReasonForDenialChestXray(getString(data, "reasonForDenialChestXray"));
            diag.setReasonForDenialChestXrayOther(getString(data, "reasonForDenialChestXrayOther"));
            diag.setIsDigitalChestXrayConducted(getBool(data, "isDigitalChestXrayConducted"));
            diag.setReasonNotConductedChestXray(getString(data, "reasonNotConductedChestXray"));
            diag.setReasonNotConductedChestXrayOther(getString(data, "reasonNotConductedChestXrayOther"));
            diag.setDigitalChestXrayResult(getString(data, "digitalChestXrayResult"));

            diag.setIsReferredForSputumCollection(getBool(data, "isReferredForSputumCollection"));
            diag.setReasonForDenialSputum(getString(data, "reasonForDenialSputum"));
            diag.setReasonForDenialSputumOther(getString(data, "reasonForDenialSputumOther"));
            diag.setSputumSubmittedAt(getString(data, "sputumSubmittedAt"));
            // The today/yesterday window is enforced in the app: records can sync days after entry.
            if (Boolean.FALSE.equals(getBool(data, "isSputumCollected"))) {
                diag.setSputumCollectionDate(null);
            } else if (data.containsKey("sputumCollectionDate")) {
                diag.setSputumCollectionDate(getTimestamp(data, "sputumCollectionDate"));
            }

            diag.setIsTruenatConducted(getBool(data, "isTruenatConducted"));
            diag.setReasonNotConductedNaat(getString(data, "reasonNotConductedNaat"));
            diag.setReasonNotConductedNaatOther(getString(data, "reasonNotConductedNaatOther"));
            diag.setTruenatResult(getString(data, "truenatResult"));

            diag.setRecommendedForLiquidCulture(getBool(data, "recommendedForLiquidCulture"));
            // PRD: liquid culture result can be updated after submission (results come after 40-45 days)
            if (data.containsKey("liquidCultureResult")) {
                diag.setLiquidCultureResult(getString(data, "liquidCultureResult"));
            }
            diag.setCreatedBy(getString(data, "createdBy"));
            diag.setModifiedBy(getString(data, "createdBy"));
            diag.setDeleted(false);
            if (diag.getVanID() == null && vanID != null) { diag.setVanID(vanID); diag.setParkingPlaceID(parkingPlaceID); }
            diag.setProcessed("N");

            diagnosticsRepo.save(diag);
            if (isNew) diagnosticsRepo.updateVanSerialNo(diag.getId());

            Map<String, Object> result = new HashMap<>();
            result.put("benRegID", benRegID);
            results.add(result);
        }
        return results;
    }

    @Override
    public Map<String, Object> getAllDiagnostics(Integer providerServiceMapID, Integer villageID) throws Exception {
        List<StopTBDiagnostics> list = (villageID != null)
                ? diagnosticsRepo.findAllByProviderServiceMapIDAndVillageID(providerServiceMapID, villageID)
                : diagnosticsRepo.findAllByProviderServiceMapID(providerServiceMapID);
        List<Map<String, Object>> items = new ArrayList<>();
        for (StopTBDiagnostics d : list) items.add(diagnosticsToMap(d));
        Map<String, Object> result = new HashMap<>();
        result.put("data", items);
        result.put("count", items.size());
        return result;
    }

    // ── By id, for the changes feed ───────────────────────────────────────────

    @Override
    public Map<Long, Map<String, Object>> getNurseTBScreeningsByIds(Collection<Long> ids) {
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        for (TBScreening s : tbScreeningRepo.findAllById(ids)) {
            if (!Boolean.TRUE.equals(s.getDeleted())) out.put(s.getId(), screeningToMap(s));
        }
        return out;
    }

    @Override
    public Map<Long, Map<String, Object>> getGeneralExaminationsByIds(Collection<Long> ids) {
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        for (StopTBGeneralExamination e : generalExaminationRepo.findAllById(ids)) {
            if (!Boolean.TRUE.equals(e.getDeleted())) out.put(e.getId(), examToMap(e));
        }
        return out;
    }

    @Override
    public Map<Long, Map<String, Object>> getDiagnosticsByIds(Collection<Long> ids) {
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        for (StopTBDiagnostics d : diagnosticsRepo.findAllById(ids)) {
            if (!Boolean.TRUE.equals(d.getDeleted())) out.put(d.getId(), diagnosticsToMap(d));
        }
        return out;
    }

    @Override
    public Map<Long, Map<String, Object>> getGeneralOpdByVisitIds(Collection<Long> benVisitIds) {
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> m : stopTBPrescriptionService.getStandardOpdRecordsByVisitIds(benVisitIds)) {
            out.put((Long) m.get("id"), m);
        }
        return out;
    }

    @Override
    public Map<Long, Map<String, Object>> getLegacyGeneralOpdByIds(Collection<Long> ids) {
        List<StopTBGeneralOpd> rows = new ArrayList<>();
        Set<Long> visitCodes = new HashSet<>();
        for (StopTBGeneralOpd o : generalOpdRepo.findAllById(ids)) {
            if (Boolean.TRUE.equals(o.getDeleted()) || isStatusOnly(o)) continue;
            rows.add(o);
            if (o.getVisitCode() != null) visitCodes.add(o.getVisitCode());
        }
        Set<Long> standard = stopTBPrescriptionService.visitCodesWithStandardOpd(visitCodes);
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        for (StopTBGeneralOpd o : rows) {
            if (o.getVisitCode() == null || !standard.contains(o.getVisitCode())) out.put(o.getId(), opdToMap(o));
        }
        return out;
    }

    private Map<String, Object> diagnosticsToMap(StopTBDiagnostics d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.getId());
        m.put("benRegID", d.getBenRegID());
        m.put("providerServiceMapID", d.getProviderServiceMapID());
        m.put("visitDate", d.getVisitDate());
        m.put("nikshayId", d.getNikshayId());
        m.put("isReferredForDigitalChestXray", d.getIsReferredForDigitalChestXray());
        m.put("reasonForDenialChestXray", d.getReasonForDenialChestXray());
        m.put("reasonForDenialChestXrayOther", d.getReasonForDenialChestXrayOther());
        m.put("isDigitalChestXrayConducted", d.getIsDigitalChestXrayConducted());
        m.put("reasonNotConductedChestXray", d.getReasonNotConductedChestXray());
        m.put("reasonNotConductedChestXrayOther", d.getReasonNotConductedChestXrayOther());
        m.put("digitalChestXrayResult", d.getDigitalChestXrayResult());
        m.put("isReferredForSputumCollection", d.getIsReferredForSputumCollection());
        m.put("reasonForDenialSputum", d.getReasonForDenialSputum());
        m.put("reasonForDenialSputumOther", d.getReasonForDenialSputumOther());
        m.put("sputumSubmittedAt", d.getSputumSubmittedAt());
        m.put("sputumCollectionDate", d.getSputumCollectionDate());
        m.put("isTruenatConducted", d.getIsTruenatConducted());
        m.put("reasonNotConductedNaat", d.getReasonNotConductedNaat());
        m.put("reasonNotConductedNaatOther", d.getReasonNotConductedNaatOther());
        m.put("truenatResult", d.getTruenatResult());
        m.put("recommendedForLiquidCulture", d.getRecommendedForLiquidCulture());
        m.put("liquidCultureResult", d.getLiquidCultureResult());
        m.put("createdBy", d.getCreatedBy());
        m.put("createdDate", d.getCreatedDate());
        m.put("updateDate", d.getLastModDate());
        m.put("updatedBy", d.getModifiedBy());
        return m;
    }

    // ── Standard table dual-writes ────────────────────────────────────────────

    private Map<String, Object> getRegistrationExtras(Long beneficiaryRegID) {
        try {
            RMNCHMBeneficiarymapping mapping = beneficiaryRepo.getById(BigInteger.valueOf(beneficiaryRegID));
            RMNCHMBeneficiarydetail detail = (mapping != null && mapping.getBenDetailsId() != null)
                    ? beneficiaryRepo.getDetailsById(mapping.getBenDetailsId())
                    : null;
            if (detail != null && detail.getOtherFields() != null && !detail.getOtherFields().isEmpty()) {
                return new ObjectMapper().readValue(detail.getOtherFields(), Map.class);
            }
        } catch (Exception e) {
            logger.warn("Cannot read otherFields for benRegID: " + beneficiaryRegID);
        }
        return Collections.emptyMap();
    }

    // Latest non-null height/weight/bmi/temperatureValue for the beneficiary. Identity-API's
    // syncDataToAmrit writes these to t_phy_anthropometry / t_phy_vitals at registration;
    // otherFields is only a fallback for beneficiaries registered before that.
    private Map<String, Object> getLatestAnthropometry(Long beneficiaryRegID) {
        Map<String, Object> values = new HashMap<>();
        for (BenAnthropometryDetail a : benAnthropometryRepo.findByBeneficiaryRegIDOrderByCreatedDateDesc(beneficiaryRegID)) {
            if (a.getHeightCm() != null) values.putIfAbsent("height", a.getHeightCm());
            if (a.getWeightKg() != null) values.putIfAbsent("weight", a.getWeightKg());
            if (a.getBmi() != null) values.putIfAbsent("bmi", a.getBmi());
        }
        for (BenPhysicalVitalDetail v : benPhysicalVitalRepo.findByBeneficiaryRegIDOrderByCreatedDateDesc(beneficiaryRegID)) {
            if (v.getTemperature() != null) {
                values.put("temperatureValue", v.getTemperature());
                break;
            }
        }
        Map<String, Object> extras = getRegistrationExtras(beneficiaryRegID);
        for (String key : List.of("height", "weight", "bmi", "temperatureValue")) {
            if (extras.get(key) instanceof Number) values.putIfAbsent(key, extras.get(key));
        }
        return values;
    }

    private void dualWriteExamToStandardTables(StopTBGeneralExamination exam, Long beneficiaryRegID,
            BenVisitDetail visit, String createdBy, Integer vanID, Integer parkingPlaceID) {
        try {
            Map<String, Object> extras = getLatestAnthropometry(beneficiaryRegID);
            writeAnthropometry(extras, beneficiaryRegID, visit, createdBy, vanID, parkingPlaceID);
            writeVitals(exam, extras, beneficiaryRegID, visit, createdBy, vanID, parkingPlaceID);
            writePhyGeneralExam(exam, beneficiaryRegID, visit, createdBy, vanID, parkingPlaceID);
            if (Boolean.TRUE.equals(exam.getReferralToHWCNeeded())) {
                writeReferral(beneficiaryRegID, visit, createdBy, vanID, parkingPlaceID);
            }
        } catch (Exception e) {
            logger.error("Dual-write exam to standard tables failed for benRegID: " + beneficiaryRegID, e);
        }
    }

    private void writeAnthropometry(Map<String, Object> extras, Long beneficiaryRegID,
            BenVisitDetail visit, String createdBy, Integer vanID, Integer parkingPlaceID) {
        // An all-null row would become the latest one and hide the registration values
        if (!(extras.get("height") instanceof Number) && !(extras.get("weight") instanceof Number)
                && !(extras.get("bmi") instanceof Number)) return;
        try {
            BenAnthropometryDetail a = new BenAnthropometryDetail();
            a.setBeneficiaryRegID(beneficiaryRegID);
            a.setBenVisitID(visit.getBenVisitId());
            a.setVisitCode(visit.getVisitCode());
            a.setProviderServiceMapID(visit.getProviderServiceMapID());
            a.setCreatedBy(createdBy);
            a.setVanID(vanID);
            a.setParkingPlaceID(parkingPlaceID);
            Object h = extras.get("height");
            Object w = extras.get("weight");
            Object b = extras.get("bmi");
            if (h instanceof Number) a.setHeightCm(((Number) h).doubleValue());
            if (w instanceof Number) a.setWeightKg(((Number) w).doubleValue());
            if (b instanceof Number) a.setBmi(((Number) b).doubleValue());
            benAnthropometryRepo.save(a);
        } catch (Exception e) {
            logger.error("writeAnthropometry failed for benRegID: " + beneficiaryRegID, e);
        }
    }

    private void writeVitals(StopTBGeneralExamination exam, Map<String, Object> extras,
            Long beneficiaryRegID, BenVisitDetail visit, String createdBy, Integer vanID, Integer parkingPlaceID) {
        try {
            BenPhysicalVitalDetail v = new BenPhysicalVitalDetail();
            v.setBeneficiaryRegID(beneficiaryRegID);
            v.setBenVisitID(visit.getBenVisitId());
            v.setVisitCode(visit.getVisitCode());
            v.setProviderServiceMapID(visit.getProviderServiceMapID());
            v.setCreatedBy(createdBy);
            v.setVanID(vanID);
            v.setParkingPlaceID(parkingPlaceID);
            Object t = extras.get("temperatureValue");
            if (t instanceof Number) v.setTemperature(((Number) t).doubleValue());
            if (exam.getPulseRate() != null) v.setPulseRate(exam.getPulseRate().shortValue());
            if (exam.getSystolicBP() != null) v.setSystolicBP(exam.getSystolicBP().shortValue());
            if (exam.getDiastolicBP() != null) v.setDiastolicBP(exam.getDiastolicBP().shortValue());
            if (exam.getRandomBloodSugar() != null) v.setBloodGlucoseRandom(exam.getRandomBloodSugar().shortValue());
            benPhysicalVitalRepo.save(v);
        } catch (Exception e) {
            logger.error("writeVitals failed for benRegID: " + beneficiaryRegID, e);
        }
    }

    private void writePhyGeneralExam(StopTBGeneralExamination exam, Long beneficiaryRegID,
            BenVisitDetail visit, String createdBy, Integer vanID, Integer parkingPlaceID) {
        try {
            PhyGeneralExamination g = new PhyGeneralExamination();
            g.setBeneficiaryRegID(beneficiaryRegID);
            g.setBenVisitID(visit.getBenVisitId());
            g.setVisitCode(visit.getVisitCode());
            g.setProviderServiceMapID(visit.getProviderServiceMapID());
            g.setCreatedBy(createdBy);
            g.setVanID(vanID);
            g.setParkingPlaceID(parkingPlaceID);
            g.setPallor(exam.getPallor());
            g.setJaundice(exam.getIcterus());
            g.setCyanosis(exam.getCyanosis());
            g.setClubbing(exam.getClubbing());
            g.setLymphadenopathy(exam.getLymphadenopathy());
            g.setEdema(exam.getOedema());
            phyGeneralExaminationRepo.save(g);
        } catch (Exception e) {
            logger.error("writePhyGeneralExam failed for benRegID: " + beneficiaryRegID, e);
        }
    }

    private void writeReferral(Long beneficiaryRegID, BenVisitDetail visit,
            String createdBy, Integer vanID, Integer parkingPlaceID) {
        try {
            BenReferDetails r = new BenReferDetails();
            r.setBeneficiaryRegID(beneficiaryRegID);
            r.setBenVisitID(visit.getBenVisitId());
            r.setVisitCode(visit.getVisitCode());
            r.setProviderServiceMapID(visit.getProviderServiceMapID());
            r.setCreatedBy(createdBy);
            r.setVanID(vanID);
            r.setParkingPlaceID(parkingPlaceID);
            r.setReferredToInstituteName("HWC");
            r.setReferralReason("Stop TB Referral");
            benReferDetailsRepo.save(r);
        } catch (Exception e) {
            logger.error("writeReferral failed for benRegID: " + beneficiaryRegID, e);
        }
    }

    private void dualWriteOpdToStandardTables(StopTBGeneralOpd opd, Long beneficiaryRegID,
            BenVisitDetail visit, String createdBy, Integer vanID, Integer parkingPlaceID) {
        try {
            writeChiefComplaint(opd.getChiefComplaint(), beneficiaryRegID, visit, createdBy, vanID, parkingPlaceID);
            writePrescription(opd, beneficiaryRegID, visit, createdBy, vanID, parkingPlaceID);
        } catch (Exception e) {
            logger.error("Dual-write OPD to standard tables failed for benRegID: " + beneficiaryRegID, e);
        }
    }

    private void writeChiefComplaint(String complaint, Long beneficiaryRegID, BenVisitDetail visit,
            String createdBy, Integer vanID, Integer parkingPlaceID) {
        if (complaint == null || complaint.isBlank()) return;
        try {
            BenChiefComplaint c = new BenChiefComplaint();
            c.setBeneficiaryRegID(beneficiaryRegID);
            c.setBenVisitID(visit.getBenVisitId());
            c.setVisitCode(visit.getVisitCode());
            c.setProviderServiceMapID(visit.getProviderServiceMapID());
            c.setCreatedBy(createdBy);
            c.setVanID(vanID);
            c.setParkingPlaceID(parkingPlaceID);
            c.setChiefComplaint(complaint);
            benChiefComplaintRepo.save(c);
        } catch (Exception e) {
            logger.error("writeChiefComplaint failed for benRegID: " + beneficiaryRegID, e);
        }
    }

    private void writePrescription(StopTBGeneralOpd opd, Long beneficiaryRegID, BenVisitDetail visit,
            String createdBy, Integer vanID, Integer parkingPlaceID) {
        if (opd.getMedication() == null || opd.getMedication().isBlank()) return;
        try {
            PrescriptionDetail p = new PrescriptionDetail();
            p.setBeneficiaryRegID(beneficiaryRegID);
            p.setBenVisitID(visit.getBenVisitId());
            p.setVisitCode(visit.getVisitCode());
            p.setProviderServiceMapID(visit.getProviderServiceMapID());
            p.setCreatedBy(createdBy);
            p.setVanID(vanID);
            p.setParkingPlaceID(parkingPlaceID);
            p.setInstruction(opd.getNotes());
            p = prescriptionDetailRepo.save(p);

            PrescribedDrugDetail d = new PrescribedDrugDetail();
            d.setBeneficiaryRegID(beneficiaryRegID);
            d.setBenVisitID(visit.getBenVisitId());
            d.setVisitCode(visit.getVisitCode());
            d.setProviderServiceMapID(visit.getProviderServiceMapID());
            d.setCreatedBy(createdBy);
            d.setVanID(vanID);
            d.setParkingPlaceID(parkingPlaceID);
            d.setPrescriptionID(p.getPrescriptionID());
            d.setDrugName(opd.getMedication());
            d.setDose(opd.getDosage());
            d.setFrequency(opd.getFrequency());
            d.setDuration(opd.getDuration());
            prescribedDrugDetailRepo.save(d);
        } catch (Exception e) {
            logger.error("writePrescription failed for benRegID: " + beneficiaryRegID, e);
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private String toJsonString(Object value) {
        if (value == null) return null;
        if (value instanceof String) return (String) value;
        return new com.google.gson.Gson().toJson(value);
    }

    private String getString(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v != null ? v.toString() : null;
    }

    private static final int OTHER_SYMPTOMS_DETAILS_MAX_LENGTH = 200;

    private String normalizeOtherSymptomsDetails(String details) {
        if (details == null || details.trim().isEmpty()) return null;
        String trimmed = details.trim();
        return trimmed.length() > OTHER_SYMPTOMS_DETAILS_MAX_LENGTH
                ? trimmed.substring(0, OTHER_SYMPTOMS_DETAILS_MAX_LENGTH)
                : trimmed;
    }

    private Long getLong(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).longValue();
        try { return Long.parseLong(v.toString()); } catch (Exception e) { return null; }
    }

    private Integer getInt(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).intValue();
        try { return Integer.parseInt(v.toString()); } catch (Exception e) { return null; }
    }

    private Double getDouble(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).doubleValue();
        try { return Double.parseDouble(v.toString()); } catch (Exception e) { return null; }
    }

    private Boolean getBool(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Boolean) return (Boolean) v;
        return Boolean.parseBoolean(v.toString());
    }

    private Timestamp getTimestamp(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Number) return new Timestamp(((Number) v).longValue());
        try { return new Timestamp(Long.parseLong(v.toString())); } catch (Exception e) { return null; }
    }

}
