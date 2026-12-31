package com.iemr.flw.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.flw.domain.iemr.*;
import com.iemr.flw.dto.identity.GetBenRequestHandler;
import com.iemr.flw.dto.iemr.*;
import com.iemr.flw.masterEnum.GroupName;
import com.iemr.flw.masterEnum.StateCode;
import com.iemr.flw.repo.identity.BeneficiaryRepo;
import com.iemr.flw.repo.iemr.*;
import com.iemr.flw.service.IncentiveLogicService;
import com.iemr.flw.service.IncentiveService;
import com.iemr.flw.service.MaternalHealthService;
import com.iemr.flw.utils.JwtUtil;
import com.iemr.flw.utils.exception.IEMRException;
import jakarta.transaction.Transactional;
import org.modelmapper.ModelMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
public class MaternalHealthServiceImpl implements MaternalHealthService {

    private final Logger logger = LoggerFactory.getLogger(MaternalHealthServiceImpl.class);

    @Autowired
    PregnantWomanRegisterRepo pregnantWomanRegisterRepo;

    @Autowired
    private ANCVisitRepo ancVisitRepo;

    @Autowired
    private AncCareRepo ancCareRepo;

    @Autowired
    private PNCVisitRepo pncVisitRepo;

    @Autowired
    private PNCCareRepo pncCareRepo;

    @Autowired
    private BenVisitDetailsRepo benVisitDetailsRepo;

    @Autowired
    private BeneficiaryRepo beneficiaryRepo;

    @Autowired
    private PmsmaRepo pmsmaRepo;

    @Autowired
    private IncentivesRepo incentivesRepo;

    @Autowired
    private UserServiceRoleRepo userRepo;

    @Autowired
    private IncentiveRecordRepo recordRepo;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private IncentiveLogicService incentiveLogicService;


    ObjectMapper mapper = new ObjectMapper();

    ModelMapper modelMapper = new ModelMapper();


    @Autowired
    private SMSServiceImpl smsServiceImpl;

    @Autowired
    private AncCounsellingCareRepo ancCounsellingCareRepo;


    public static final List<String> PNC_PERIODS =
            Arrays.asList("1st Day", "3rd Day", "7th Day", "14th Day", "21st Day", "28th Day", "42nd Day");

    private final ConcurrentHashMap<String, Object> lockMap = new ConcurrentHashMap<>();


    @Override
    public String registerPregnantWoman(List<PregnantWomanDTO> pregnantWomanDTOs) {

        try {
            List<PregnantWomanRegister> pwrList = new ArrayList<>();
            pregnantWomanDTOs.forEach(it -> {
                PregnantWomanRegister pwr =
                        pregnantWomanRegisterRepo.findPregnantWomanRegisterByBenIdAndIsActive(it.getBenId(), true);

                if (pwr != null) {
                    Long id = pwr.getId();
                    modelMapper.map(it, pwr);
                    pwr.setId(id);
                } else {
                    pwr = new PregnantWomanRegister();
                    modelMapper.map(it, pwr);
                    pwr.setId(null);
                }
                pwrList.add(pwr);
            });
            pregnantWomanRegisterRepo.saveAll(pwrList);

            logger.info(pwrList.size() + " Pregnant Woman details saved");
            return "no of pwr details saved: " + pwrList.size();
        } catch (Exception e) {
            logger.error(e.getMessage());
        }
        return null;
    }

    @Override
    public List<PregnantWomanDTO> getPregnantWoman(GetBenRequestHandler dto) {
        try {
            String user = beneficiaryRepo.getUserName(dto.getAshaId());
            List<PregnantWomanRegister> pregnantWomanRegisterList =
                    pregnantWomanRegisterRepo.getPWRWithBen(user, dto.getFromDate(), dto.getToDate());

            return pregnantWomanRegisterList.stream()
                    .map(pregnantWomanRegister -> mapper.convertValue(pregnantWomanRegister, PregnantWomanDTO.class))
                    .collect(Collectors.toList());
        } catch (Exception e) {
            logger.error(e.getMessage());
        }
        return null;
    }

    @Override
    public List<ANCVisitDTO> getANCVisits(GetBenRequestHandler dto) {
        try {
            String user = beneficiaryRepo.getUserName(dto.getAshaId());
            List<ANCVisit> ancVisits = ancVisitRepo.getANCForPW(user, dto.getFromDate(), dto.getToDate());
            checkAndAddIncentives(ancVisits, dto.getAshaId());

            return ancVisits.stream()
                    .map(anc -> mapper.convertValue(anc, ANCVisitDTO.class))
                    .collect(Collectors.toList());
        } catch (Exception e) {
            logger.error("ANC VISIT :---------------------" + e.getMessage());
        }
        return null;
    }

    @Override
    public String saveANCVisit(List<ANCVisitDTO> ancVisitDTOs, Integer userId) {
        try {

            logger.info("ANC save process started. Total records: {}", ancVisitDTOs.size());

            List<ANCVisit> ancList = new ArrayList<>();
            List<AncCare> ancCareList = new ArrayList<>();

            ancVisitDTOs.forEach(it -> {

                logger.info("Processing Beneficiary Id: {} ANC Visit: {}", it.getBenId(), it.getAncVisit());
                logger.info("Processing Beneficiary Id: {} ANC Visit: {}", it.getBenId(), it.getIsPaiucdId());

                List<ANCVisit> ancVisitList =
                        ancVisitRepo.findANCVisitByBenIdAndAncVisitAndIsActive(it.getBenId(), it.getAncVisit(), true);
                ANCVisit ancVisit = new ANCVisit();
                if (!ancVisitList.isEmpty()) {
                    ancVisit = ancVisitList.get(0);
                }
                logger.info("ANC visit fetch completed");

                if (ancVisit != null) {

                    logger.info("Existing ANC visit found for BenId: {}", it.getBenId());

                    Long id = ancVisit.getId();
                    modelMapper.map(it, ancVisit);
                    ancVisit.setId(id);

                } else {

                    logger.info("New ANC visit will be created for BenId: {}", it.getBenId());

                    ancVisit = new ANCVisit();
                    modelMapper.map(it, ancVisit);
                    ancVisit.setId(null);

                    Long benRegId = beneficiaryRepo.getRegIDFromBenId(it.getBenId());

                    logger.info("Beneficiary Reg Id fetched: {}", benRegId);

                    // Saving data in BenVisitDetails table
                    PregnantWomanRegister pwr = pregnantWomanRegisterRepo
                            .findPregnantWomanRegisterByBenIdAndIsActive(it.getBenId(), true);

                    logger.info("PregnantWomanRegister fetched");

                    BenVisitDetail benVisitDetail = new BenVisitDetail();
                    modelMapper.map(it, benVisitDetail);

                    benVisitDetail.setBeneficiaryRegId(benRegId);
                    benVisitDetail.setVisitCategory("ANC");
                    benVisitDetail.setVisitReason("Follow Up");
                    benVisitDetail.setPregnancyStatus("Yes");
                    benVisitDetail.setProcessed("N");
                    benVisitDetail.setModifiedBy(it.getUpdatedBy());
                    benVisitDetail.setLastModDate(it.getUpdatedDate());
                    benVisitDetail.setProviderServiceMapID(it.getProviderServiceMapID());

                    logger.info("Saving BenVisitDetail");

                    benVisitDetail = benVisitDetailsRepo.save(benVisitDetail);

                    logger.info("BenVisitDetail saved with id: {}", benVisitDetail.getBenVisitId());

                    // Saving Data in AncCare table
                    AncCare ancCare = new AncCare();
                    modelMapper.map(it, ancCare);

                    ancCare.setBenVisitId(benVisitDetail.getBenVisitId());
                    ancCare.setBeneficiaryRegId(benRegId);

                    if (pwr != null) {

                        logger.info("LMP found calculating EDD");

                        ancCare.setLastMenstrualPeriodLmp(pwr.getLmpDate());

                        Calendar cal = Calendar.getInstance();
                        cal.setTime(pwr.getLmpDate());
                        cal.add(Calendar.DAY_OF_WEEK, 280);

                        ancCare.setExpectedDateofDelivery(new Timestamp(cal.getTime().getTime()));
                    }

                    ancCare.setTrimesterNumber(it.getAncVisit().shortValue());
                    ancCare.setModifiedBy(it.getUpdatedBy());
                    ancCare.setLastModDate(it.getUpdatedDate());
                    ancCare.setProcessed("N");

                    ancCareList.add(ancCare);

                    logger.info("AncCare added to list");
                }

                ancList.add(ancVisit);
                logger.info("ANCVisit added to list");

            });

            logger.info("Saving ANCVisit list");

            ancVisitRepo.saveAll(ancList);

            logger.info("ANCVisit saved successfully");

            logger.info("Saving AncCare list");

            ancCareRepo.saveAll(ancCareList);

            logger.info("AncCare saved successfully");

            logger.info("ANC visit details saved");
            checkAndAddIncentives(ancList, userId);
            resyncAncIncentiveDocs(ancList);

            return "no of anc details saved: " + ancList.size();

        } catch (Exception e) {

            logger.error("Saving ANC visit details failed with error : {}", e.getMessage());
            logger.error("Full exception : ", e);

        }
        return null;
    }

    @Override
    public List<PmsmaDTO> getPmsmaRecords(GetBenRequestHandler dto) {
        try {
            String user = beneficiaryRepo.getUserName(dto.getAshaId());
            List<PMSMA> pmsmaList = pmsmaRepo.getAllPmsmaByAshaId(user, dto.getFromDate(), dto.getToDate());
            return pmsmaList.stream()
                    .map(pmsma -> mapper.convertValue(pmsma, PmsmaDTO.class))
                    .collect(Collectors.toList());
        } catch (Exception e) {
            logger.error(e.getMessage());
        }
        return null;
    }

    @Override
    public String savePmsmaRecords(List<PmsmaDTO> pmsmaDTOs) {
        try {
            List<PMSMA> pmsmaList = new ArrayList<>();
            pmsmaDTOs.forEach(it -> {
                PMSMA pmsma =
                        pmsmaRepo.findPMSMAByBenIdAndIsActive(it.getBenId(), true);
                if (pmsma != null) {
                    Long id = pmsma.getId();
                    modelMapper.map(it, pmsma);
                    pmsma.setId(id);
                } else {
                    pmsma = new PMSMA();
                    modelMapper.map(it, pmsma);
                    pmsma.setId(null);
                }
                pmsmaList.add(pmsma);
            });
            pmsmaRepo.saveAll(pmsmaList);
            logger.info("PMSMA details saved");

            checkAndAddHighRisk(pmsmaList);

            return "No. of PMSMA records saved: " + pmsmaList.size();
        } catch (Exception e) {
            logger.info("Saving PMSMA details failed with error : " + e.getMessage());
        }
        return null;
    }

    private void checkAndAddHighRisk(List<PMSMA> pmsmaList) {
        IncentiveActivity incentiveActivityAM = incentivesRepo.findIncentiveMasterByNameAndGroup("EPMSMA_HRP_IDENTIFIED", GroupName.MATERNAL_HEALTH.getDisplayName());
        IncentiveActivity incentiveActivityCH = incentivesRepo.findIncentiveMasterByNameAndGroup("EPMSMA_HRP_IDENTIFIED", GroupName.ACTIVITY.getDisplayName());
        if (incentiveActivityAM != null) {
            pmsmaList.forEach(pmsma -> {
                if (pmsma.getHighRiskPregnant()) {
                    addIncentiveForHighRisk(incentiveActivityAM, pmsma);

                }

            });
        }

        if (incentiveActivityCH != null) {
            pmsmaList.forEach(pmsma -> {
                if (pmsma.getHighRiskPregnant()) {
                    addIncentiveForHighRisk(incentiveActivityCH, pmsma);

                }

            });
        }

    }

    private void addIncentiveForHighRisk(IncentiveActivity incentiveActivity, PMSMA pmsma) {
        IncentiveActivityRecord record = recordRepo
                .findRecordByActivityIdCreatedDateBenId(incentiveActivity.getId(), pmsma.getVisitDate(), pmsma.getBenId(),userRepo.getUserIdByName(pmsma.getCreatedBy()));
        // get bene details

        if (record == null) {
            record = new IncentiveActivityRecord();
            record.setActivityId(incentiveActivity.getId());
            record.setCreatedDate(pmsma.getVisitDate());
            record.setCreatedBy(pmsma.getCreatedBy());
            record.setStartDate(pmsma.getVisitDate());
            record.setEndDate(pmsma.getVisitDate());
            record.setUpdatedDate(pmsma.getVisitDate());
            record.setUpdatedBy(pmsma.getCreatedBy());
            record.setBenId(pmsma.getBenId());
            record.setAshaId(userRepo.getUserIdByName(pmsma.getCreatedBy()));
            record.setAmount(Long.valueOf(incentiveActivity.getRate()));
            recordRepo.save(record);
        }
    }

    @Override
    public List<PNCVisitDTO> getPNCVisits(GetBenRequestHandler dto) {
        try {
            String user = beneficiaryRepo.getUserName(dto.getAshaId());
            List<PNCVisit> pncVisits = pncVisitRepo.getPNCForPW(user);
            return pncVisits.stream()
                    .map(pnc -> mapper.convertValue(pnc, PNCVisitDTO.class))
                    .collect(Collectors.toList());
        } catch (Exception e) {
            logger.error(e.getMessage());
        }
        return null;
    }

    @Override
    public String savePNCVisit(List<PNCVisitDTO> pncVisitDTOs) {
        try {
            List<PNCVisit> pncList = new ArrayList<>();
            List<PNCCare> pncCareList = new ArrayList<>();
            pncVisitDTOs.forEach(it -> {
                PNCVisit pncVisit =
                        pncVisitRepo.findPNCVisitByBenIdAndPncPeriodAndIsActive(it.getBenId(), it.getPncPeriod(), true);

                if (pncVisit != null) {
                    Long id = pncVisit.getId();
                    modelMapper.map(it, pncVisit);
                    pncVisit.setId(id);
                } else {
                    pncVisit = new PNCVisit();
                    modelMapper.map(it, pncVisit);
                    pncVisit.setId(null);

                    Long benRegId = beneficiaryRepo.getRegIDFromBenId(it.getBenId());

                    // Saving data in BenVisitDetails table
                    BenVisitDetail benVisitDetail = new BenVisitDetail();
                    modelMapper.map(it, benVisitDetail);
                    benVisitDetail.setBeneficiaryRegId(benRegId);
                    benVisitDetail.setVisitCategory("PNC");
                    benVisitDetail.setVisitReason("Follow Up");
                    benVisitDetail.setPregnancyStatus("No");
                    benVisitDetail.setProcessed("N");
                    benVisitDetail.setModifiedBy(it.getUpdatedBy());
                    benVisitDetail.setLastModDate(it.getUpdatedDate());
                    benVisitDetail = benVisitDetailsRepo.save(benVisitDetail);

                    // Saving Data in AncCare table
                    PNCCare pncCare = new PNCCare();
                    modelMapper.map(it, pncCare);
                    pncCare.setBenVisitId(benVisitDetail.getBenVisitId());
                    pncCare.setBeneficiaryRegId(benRegId);
                    pncCare.setVisitNo((short) PNC_PERIODS.indexOf(it.getPncPeriod()));
                    pncCare.setModifiedBy(it.getUpdatedBy());
                    pncCare.setLastModDate(it.getUpdatedDate());
                    pncCare.setProcessed("N");
                    pncCareList.add(pncCare);
                    checkAndAddAntaraIncentive(pncVisit);
                }
                pncList.add(pncVisit);
            });
            pncVisitRepo.saveAll(pncList);
            pncCareRepo.saveAll(pncCareList);
            logger.info("PNC visit details saved");
            return "no of pnc details saved: " + pncList.size();
        } catch (Exception e) {
            logger.error("Saving PNC visit details failed", e);

        }
        return null;
    }

    @Override
    @Transactional
    public String saveANCVisitQuestions(
            List<AncCounsellingCareDTO> dtos,
            String authorization) throws IEMRException {

        if (dtos == null || dtos.isEmpty()) {
            throw new IllegalArgumentException("ANC visit data is mandatory");
        }

        Integer userId = jwtUtil.extractUserId(authorization);
        String userName = userRepo.getUserNamedByUserId(userId);

        DateTimeFormatter formatter = DateTimeFormatter
                .ofPattern("dd-MM-uuuu")
                .withResolverStyle(java.time.format.ResolverStyle.STRICT);

        List<AncCounsellingCare> entities = new ArrayList<>();

        for (AncCounsellingCareDTO dto : dtos) {

            if (dto == null) {
                throw new IllegalArgumentException(
                        "ANC visit record cannot be null");
            }

            logger.info(
                    "ANC counselling DTO received: id={}, visitDate={}",
                    dto.getId(),
                    dto.getVisitDate()
            );

            if (dto.getId() != null && dto.getId() < 0) {
                throw new IllegalArgumentException(
                        "id must be zero, null, or a positive existing record ID");
            }

            if (dto.getBeneficiaryId() == null
                    || dto.getBeneficiaryId() <= 0) {
                throw new IllegalArgumentException(
                        "Valid beneficiaryId is mandatory");
            }

            if (!StringUtils.hasText(dto.getVisitDate())) {
                throw new IllegalArgumentException("visitDate is mandatory");
            }

            AncCounsellingCareListDTO fields = dto.getFields();

            if (fields == null) {
                throw new IllegalArgumentException("fields object is mandatory");
            }

            LocalDate visitDate;
            try {
                visitDate = LocalDate.parse(
                        dto.getVisitDate().trim(), formatter);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(
                        "Invalid visitDate, expected dd-MM-yyyy", e);
            }

            LocalDate homeVisitDate;
            try {
                homeVisitDate = StringUtils.hasText(fields.getHomeVisitDate())
                        ? LocalDate.parse(
                        fields.getHomeVisitDate().trim(), formatter)
                        : visitDate;
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(
                        "Invalid home_visit_date, expected dd-MM-yyyy", e);
            }

            AncCounsellingCare entity;

            if (dto.getId() != null && dto.getId() > 0) {

                // Existing ID: update only. Never create if this ID is missing.
                entity = ancCounsellingCareRepo.findById(dto.getId())
                        .orElseThrow(() -> new IllegalArgumentException(
                                "ANC counselling record not found for id: "
                                        + dto.getId()));

                // Prevent updating a different beneficiary's record.
                if (!dto.getBeneficiaryId().equals(entity.getBeneficiaryId())) {
                    throw new IllegalArgumentException(
                            "beneficiaryId does not match ANC counselling record: "
                                    + dto.getId());
                }

                logger.info(
                        "Updating ANC counselling record: id={}",
                        entity.getId()
                );

            } else {

                entity = new AncCounsellingCare();
                entity.setBeneficiaryId(dto.getBeneficiaryId());
                entity.setUserId(userId);
                entity.setCreatedBy(userName);

                logger.info(
                        "Creating ANC counselling record: requestId={}",
                        dto.getId()
                );
            }

            if (entity.getAncVisitId() == null) {
                entity.setAncVisitId(0L);
            }

            entity.setVisitDate(visitDate);
            entity.setHomeVisitDate(homeVisitDate);

            entity.setSelectAll(
                    yesNoToBoolean(fields.getSelectAll()));
            entity.setSwelling(
                    yesNoToBoolean(fields.getSwelling()));
            entity.setHighBp(
                    yesNoToBoolean(fields.getHighBp()));
            entity.setConvulsions(
                    yesNoToBoolean(fields.getConvulsions()));
            entity.setAnemia(
                    yesNoToBoolean(fields.getAnemia()));
            entity.setReducedFetalMovement(
                    yesNoToBoolean(fields.getReducedFetalMovement()));
            entity.setAgeRisk(
                    yesNoToBoolean(fields.getAgeRisk()));
            entity.setChildGap(
                    yesNoToBoolean(fields.getChildGap()));
            entity.setShortHeight(
                    yesNoToBoolean(fields.getShortHeight()));
            entity.setPrePregWeight(
                    yesNoToBoolean(fields.getPrePregWeight()));
            entity.setBleeding(
                    yesNoToBoolean(fields.getBleeding()));
            entity.setMiscarriageHistory(
                    yesNoToBoolean(fields.getMiscarriageHistory()));
            entity.setFourPlusDelivery(
                    yesNoToBoolean(fields.getFourPlusDelivery()));
            entity.setFirstDelivery(
                    yesNoToBoolean(fields.getFirstDelivery()));
            entity.setTwinPregnancy(
                    yesNoToBoolean(fields.getTwinPregnancy()));
            entity.setCSectionHistory(
                    yesNoToBoolean(fields.getCSectionHistory()));
            entity.setPreExistingDisease(
                    yesNoToBoolean(fields.getPreExistingDisease()));
            entity.setFeverMalaria(
                    yesNoToBoolean(fields.getFeverMalaria()));
            entity.setJaundice(
                    yesNoToBoolean(fields.getJaundice()));
            entity.setSickleCell(
                    yesNoToBoolean(fields.getSickleCell()));
            entity.setProlongedLabor(
                    yesNoToBoolean(fields.getProlongedLabor()));
            entity.setMalpresentation(
                    yesNoToBoolean(fields.getMalpresentation()));

            entity.setUpdatedBy(userName);
            entities.add(entity);
        }

        ancCounsellingCareRepo.saveAll(entities);

        return "ANC Counselling & Care data saved successfully";
    }


    @Override
    public List<AncCounsellingCareResponseDTO> getANCCounselling(GetBenRequestHandler requestDTO) {

        List<AncCounsellingCare> entities =
                ancCounsellingCareRepo.findAllByUserId(requestDTO.getAshaId());

        List<AncCounsellingCareResponseDTO> responseDTOList = new ArrayList<>();
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("dd-MM-yyyy");

        for (AncCounsellingCare entity : entities) {

            AncCounsellingCareResponseDTO responseDTO = new AncCounsellingCareResponseDTO();
            responseDTO.setFormId("anc_form_001");
            responseDTO.setId(entity.getId());
            responseDTO.setBeneficiaryId(entity.getBeneficiaryId()); // Update with actual value
            responseDTO.setVisitDate(entity.getVisitDate().format(formatter)); // Format visit.getVisitDate()

            // 🔹 fields map
            Map<String, Object> fields = new HashMap<>();

            fields.put("home_visit_date",
                    entity.getHomeVisitDate() != null
                            ? entity.getHomeVisitDate().format(formatter)
                            : null);

            fields.put("select_all", booleanToYesNo(entity.getSelectAll()));
            fields.put("swelling", booleanToYesNo(entity.getSwelling()));
            fields.put("high_bp", booleanToYesNo(entity.getHighBp()));
            fields.put("convulsions", booleanToYesNo(entity.getConvulsions()));
            fields.put("anemia", booleanToYesNo(entity.getAnemia()));
            fields.put("reduced_fetal_movement", booleanToYesNo(entity.getReducedFetalMovement()));
            fields.put("age_risk", booleanToYesNo(entity.getAgeRisk()));
            fields.put("child_gap", booleanToYesNo(entity.getChildGap()));
            fields.put("short_height", booleanToYesNo(entity.getShortHeight()));
            fields.put("pre_preg_weight", booleanToYesNo(entity.getPrePregWeight()));
            fields.put("bleeding", booleanToYesNo(entity.getBleeding()));
            fields.put("miscarriage_history", booleanToYesNo(entity.getMiscarriageHistory()));
            fields.put("four_plus_delivery", booleanToYesNo(entity.getFourPlusDelivery()));
            fields.put("first_delivery", booleanToYesNo(entity.getFirstDelivery()));
            fields.put("twin_pregnancy", booleanToYesNo(entity.getTwinPregnancy()));
            fields.put("c_section_history", booleanToYesNo(entity.getCSectionHistory()));
            fields.put("pre_existing_disease", booleanToYesNo(entity.getPreExistingDisease()));
            fields.put("fever_malaria", booleanToYesNo(entity.getFeverMalaria()));
            fields.put("jaundice", booleanToYesNo(entity.getJaundice()));
            fields.put("sickle_cell", booleanToYesNo(entity.getSickleCell()));
            fields.put("prolonged_labor", booleanToYesNo(entity.getProlongedLabor()));
            fields.put("malpresentation", booleanToYesNo(entity.getMalpresentation()));
            fields.put("id", entity.getId());
            responseDTO.setFields(fields);
            responseDTOList.add(responseDTO);


        }
        return responseDTOList;

    }

    private String booleanToYesNo(Boolean value) {
        return Boolean.TRUE.equals(value) ? "Yes" : "No";
    }


    private Boolean yesNoToBoolean(String value) {
        return value != null && "Yes".equalsIgnoreCase(value.trim());
    }


    private void checkAndAddAntaraIncentive(PNCVisit ect) {
        Integer userId = userRepo.getUserIdByName(ect.getCreatedBy());
        Integer stateId = userRepo.getUserRole(userId).get(0).getStateId();

        // logic for assam
        if (stateId.equals(StateCode.AM.getStateCode())) {
            if (ect.getContraceptionMethod() != null && ect.getContraceptionMethod().equals("MALE STERILIZATION")) {

                IncentiveActivity maleSterilizationActivityAM =
                        incentivesRepo.findIncentiveMasterByNameAndGroup("FP_MALE_STER", GroupName.FAMILY_PLANNING.getDisplayName());

                if (maleSterilizationActivityAM != null) {
                    addIncenticeRecord(ect, userId, maleSterilizationActivityAM);
                }


            }
            if (ect.getContraceptionMethod() != null && ect.getContraceptionMethod().equals("FEMALE STERILIZATION")) {

                IncentiveActivity femaleSterilizationActivityAM =
                        incentivesRepo.findIncentiveMasterByNameAndGroup("FP_FEMALE_STER", GroupName.FAMILY_PLANNING.getDisplayName());
                if (femaleSterilizationActivityAM != null) {
                    addIncenticeRecord(ect, userId, femaleSterilizationActivityAM);
                }

            }
            if (ect.getContraceptionMethod() != null && (ect.getContraceptionMethod().equals("MiniLap") || ect.getContraceptionMethod().equals("POST PARTUM STERILIZATION (PPS)"))) {

                IncentiveActivity miniLapActivity =
                        incentivesRepo.findIncentiveMasterByNameAndGroup("FP_PPS", GroupName.FAMILY_PLANNING.getDisplayName());
                if (miniLapActivity != null) {
                    addIncenticeRecord(ect, userId, miniLapActivity);
                }
            }
            if (ect.getContraceptionMethod() != null && ect.getContraceptionMethod().equals("Condom")) {

                IncentiveActivity comdomActivity =
                        incentivesRepo.findIncentiveMasterByNameAndGroup("FP_CONDOM", GroupName.FAMILY_PLANNING.getDisplayName());
                if (comdomActivity != null) {
                    addIncenticeRecord(ect, userId, comdomActivity);
                }
            }
            if (ect.getContraceptionMethod() != null && ect.getContraceptionMethod().equals("POST PARTUM IUCD (PPIUCD) WITHIN 48 HRS OF DELIVERY")) {

                IncentiveActivity PPIUCDActivityAM =
                        incentivesRepo.findIncentiveMasterByNameAndGroup("FP_PPIUCD", GroupName.FAMILY_PLANNING.getDisplayName());

                if (PPIUCDActivityAM != null) {
                    addIncenticeRecord(ect, userId, PPIUCDActivityAM);
                }

            }


        }
        // logic for cg
        if (stateId.equals(StateCode.CG.getStateCode())) {
            if (ect.getAnyContraceptionMethod() != null) {
                if (ect.getAnyContraceptionMethod()) {
                    IncentiveActivity femaleSterilizationActivityCH =
                            incentivesRepo.findIncentiveMasterByNameAndGroup("FP_FEMALE_STER", GroupName.ACTIVITY.getDisplayName());


                    IncentiveActivity PPIUCDActivityCH =
                            incentivesRepo.findIncentiveMasterByNameAndGroup("FP_PPIUCD", GroupName.ACTIVITY.getDisplayName());

                    IncentiveActivity maleSterilizationActivityCH =
                            incentivesRepo.findIncentiveMasterByNameAndGroup("FP_MALE_STER", GroupName.ACTIVITY.getDisplayName());


                    if (PPIUCDActivityCH != null) {
                        if(ect.getContraceptionMethod()!=null){
                            if (ect.getContraceptionMethod().equals("POST PARTUM IUCD (PPIUCD)")) {
                                addIncenticeRecord(ect, userId, PPIUCDActivityCH);

                            }
                        }

                    }


                    if (femaleSterilizationActivityCH != null) {
                        if(ect.getAnyContraceptionMethod()!=null){
                            if (ect.getContraceptionMethod().equals("FEMALE STERILIZATION")) {
                                addIncenticeRecord(ect, userId, femaleSterilizationActivityCH);

                            }
                        }

                    }


                    if (maleSterilizationActivityCH != null) {
                        if (ect.getContraceptionMethod().equals("MALE STERILIZATION")) {
                            addIncenticeRecord(ect, userId, maleSterilizationActivityCH);

                        }
                    }
                }

            }

//            if (ect.getMotherDangerSign() != null
//                    && !ect.getMotherDangerSign().isEmpty()
//                    && ect.getPncPeriod() != null
//                    && ect.getPncPeriod() >= 1
//                    && ect.getPncPeriod() <= 42) {
//                IncentiveActivity highRiskPostpartumCareActivityCH =
//                        incentivesRepo.findIncentiveMasterByNameAndGroup("HIGH_RISK_POSTPARTUM_CARE", GroupName.ACTIVITY.getDisplayName());
//
//                if (highRiskPostpartumCareActivityCH != null ) {
//                    addIncenticeRecord(ect, userId, highRiskPostpartumCareActivityCH);
//                }
//
//            }
//            if (ect.getPncPeriod() == 42
//                    && !ect.getMotherDeath()
//                    && ancVisitRepo.findByBenId(ect.getBenId())
//                    .stream()
//                    .filter(ancVisit -> ancVisit.getAncVisit() != null
//                            && ancVisit.getAncVisit() >= 1
//                            && ancVisit.getAncVisit() <= 7)
//                    .anyMatch(ancVisit ->
//                            Boolean.TRUE.equals(ancVisit.getIsHrpConfirmed()))) {
//
//                IncentiveActivity highRiskPostpartumHealthCareActivityCH =
//                        incentivesRepo.findIncentiveMasterByNameAndGroup(
//                                "HIGH_RISK_POSTPARTUM_HEALTH_CHECK",
//                                GroupName.ACTIVITY.getDisplayName());
//
//                if (highRiskPostpartumHealthCareActivityCH != null) {
//                    addIncenticeRecord(ect, userId,
//                            highRiskPostpartumHealthCareActivityCH);
//                }
//            }
            if (ect.getPncPeriod() == 1 || ect.getPncPeriod() == 3 || ect.getPncPeriod() == 7) {
                  if(ect.getContraceptionMethod()!=null){
                      if ((ect.getContraceptionMethod().equals("POST PARTUM STERILIZATION (PPS)")
                              || ect.getContraceptionMethod().equals("MiniLap"))
                              && ect.getSterilisationDate() != null) {
                          IncentiveActivity ppsActivityCH =
                                  incentivesRepo.findIncentiveMasterByNameAndGroup("FP_PPS", GroupName.ACTIVITY.getDisplayName());
                          if (ppsActivityCH != null) {

                              addIncenticeRecord(ect, userId, ppsActivityCH);

                          }
                      }
                  }

            }

        }


    }



    @Transactional
    private void addIncenticeRecord(PNCVisit ect, Integer userId, IncentiveActivity antaraActivity) {

        String lockKey = antaraActivity.getId() + "_" + ect.getBenId() + "_" + ect.getPncDate();

        Object lock = lockMap.computeIfAbsent(lockKey, k -> new Object());

        synchronized (lock) {
            IncentiveActivityRecord record = recordRepo
                    .findRecordByActivityIdCreatedDateBenId(antaraActivity.getId(), ect.getPncDate(), ect.getBenId(),userId);

            if (record == null) {
                record = new IncentiveActivityRecord();
                record.setActivityId(antaraActivity.getId());
                record.setCreatedDate(ect.getPncDate());
                record.setCreatedBy(ect.getCreatedBy());
                record.setStartDate(ect.getPncDate());
                record.setEndDate(ect.getPncDate());
                record.setUpdatedDate(ect.getPncDate());
                record.setUpdatedBy(ect.getCreatedBy());
                record.setBenId(ect.getBenId());
                record.setAshaId(userId);
                record.setAmount(Long.valueOf(antaraActivity.getRate()));
                recordRepo.save(record);
            }
        }

        lockMap.remove(lockKey, lock);
    }


    /**
     * FLW-1297: an MCP card / file added to an ANC visit after its incentive was created (the visit
     * saved again with the image) is copied to the incentive's documents now, not only by the
     * 30-minute pending sync. New incentives are synced by IncentiveRecordDocListener.
     */
    private void resyncAncIncentiveDocs(List<ANCVisit> ancList) {
        try {
            ancList.stream()
                    .filter(v -> v.getBenId() != null)
                    .filter(v -> notBlankText(v.getFilePath()) || notBlankText(v.getAbortionImg1())
                            || notBlankText(v.getAbortionImg2()))
                    .map(ANCVisit::getBenId)
                    .distinct()
                    .forEach(benId -> recordRepo.findAncDocRecordIdsByBenId(benId)
                            .forEach(IncentiveDocService::syncAfterCommit));
        } catch (RuntimeException e) {
            logger.warn("ANC incentive documents could not be re-synced: {}", e.getMessage());
        }
    }

    private static boolean notBlankText(String s) {
        return s != null && !s.isBlank();
    }

    private void checkAndAddIncentives(List<ANCVisit> ancList, Integer userId) {

        Integer stateId = userRepo.getUserRole(userId).get(0).getStateId();


        // ✅ State 5 — Assam
        if (stateId.equals(5)) {
            IncentiveActivity anc1Activity = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "ANC_REGISTRATION_1ST_TRIM", GroupName.MATERNAL_HEALTH.getDisplayName());
            IncentiveActivity ancFullActivityAM = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "FULL_ANC", GroupName.MATERNAL_HEALTH.getDisplayName());
            IncentiveActivity identifiedHrpActivityAM = incentivesRepo.findIncentiveMasterByNameAndGroup("EPMSMA_HRP_IDENTIFIED", GroupName.MATERNAL_HEALTH.getDisplayName());
            IncentiveActivity comprehensiveAbortionActivityAM = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "COMPREHENSIVE_ABORTION_CARE", GroupName.MATERNAL_HEALTH.getDisplayName());
            IncentiveActivity paiucdActivityAM = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "FP_PAIUCD", GroupName.FAMILY_PLANNING.getDisplayName());

            IncentiveActivity iucdActivityAM = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "FP_IUCD", GroupName.FAMILY_PLANNING.getDisplayName());
            ancList.forEach(ancVisit -> {
                if(ancVisit.getIsAborted()){
                    if (paiucdActivityAM != null &&  ancVisit.getIsPaiucdId() != null &&  ancVisit.getIsPaiucdId()==2 &&
                            ancVisit.getIsPaiucd().toString().contains("Tubectomy")) {
                        recordAncRelatedIncentive(paiucdActivityAM, ancVisit);
                    }
                    if (iucdActivityAM != null &&  ancVisit.getIsPaiucdId() != null &&  ancVisit.getIsPaiucdId()==1 &&
                             ancVisit.getIsPaiucd().toString().contains("Copper-T")) {
                        recordAncRelatedIncentive(iucdActivityAM, ancVisit);
                    }
                }



                if (anc1Activity != null && ancVisit.getAncVisit() != null
                        && ancVisit.getAncVisit() == 1) {
                    recordAncFirstTRIMIncentive(anc1Activity, ancVisit);
                }

                if (ancFullActivityAM != null && ancVisit.getAncVisit() != null
                        && ancVisit.getAncVisit() == 4) {
                    recordFullAncIncentive(ancFullActivityAM, ancVisit);
                }


                if (comprehensiveAbortionActivityAM != null && ancVisit.getIsAborted() != null
                        && ancVisit.getIsAborted()) {
                    recordAncRelatedIncentive(comprehensiveAbortionActivityAM, ancVisit);
                }


                if (identifiedHrpActivityAM != null && ancVisit.getIsHrpConfirmed() != null
                        && ancVisit.getIsHrpConfirmed()) {
                    recordAncRelatedIncentive(identifiedHrpActivityAM, ancVisit);
                }


            });
        }

        // ✅ State 8
        if (stateId.equals(8)) {

            IncentiveActivity ancFullActivityCH = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "ANC_FOUR_CHECKUPS_SUPPORT", GroupName.ACTIVITY.getDisplayName());
            IncentiveActivity comprehensiveAbortionActivityCH = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "COMPREHENSIVE_ABORTION_CARE", GroupName.ACTIVITY.getDisplayName());
            IncentiveActivity identifiedHrpActivityCH = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "EPMSMA_HRP_IDENTIFIED", GroupName.ACTIVITY.getDisplayName());
            IncentiveActivity paiucdActivityCH = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "FP_PAIUCD", GroupName.ACTIVITY.getDisplayName());

            IncentiveActivity iucdActivityCH = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "FP_IUCD", GroupName.ACTIVITY.getDisplayName());

            ancList.forEach(ancVisit -> {


                if (ancVisit.getIsAborted()) {
                    if (paiucdActivityCH != null &&  ancVisit.getIsPaiucdId() != null &&  ancVisit.getIsPaiucdId()==2 &&
                            ancVisit.getIsPaiucd().toString().contains("Tubectomy")) {
                        recordAncRelatedIncentive(paiucdActivityCH, ancVisit);
                    }
                    if (iucdActivityCH != null && ancVisit.getIsPaiucdId() != null &&  ancVisit.getIsPaiucdId()==1
                            && ancVisit.getIsPaiucd().toString().contains("Copper-T")) {
                        recordAncRelatedIncentive(iucdActivityCH, ancVisit);
                    }
                }


                if (ancFullActivityCH != null && ancVisit.getAncVisit() != null
                        && ancVisit.getAncVisit() == 4) {
                    recordFullAncIncentive(ancFullActivityCH, ancVisit);
                }


                if (identifiedHrpActivityCH != null && ancVisit.getIsHrpConfirmed() != null
                        && ancVisit.getIsHrpConfirmed() && ancVisit.getPlaceOfAnc().equals("PMSMA Visit") ) {
                    recordAncRelatedIncentive(identifiedHrpActivityCH, ancVisit);
                }
            });
        }


    }

    private void recordAncRelatedIncentive(IncentiveActivity incentiveActivity, ANCVisit ancVisit) {
        Integer userId = userRepo.getUserIdByName(ancVisit.getCreatedBy());

        IncentiveActivityRecord record = recordRepo.findRecordByActivityIdCreatedDateBenId(incentiveActivity.getId(), ancVisit.getCreatedDate(), ancVisit.getBenId(),userId);

        if (record == null) {
            record = new IncentiveActivityRecord();
            record.setActivityId(incentiveActivity.getId());
            record.setCreatedDate(ancVisit.getAncDate());
            record.setCreatedBy(ancVisit.getCreatedBy());
            record.setUpdatedDate(ancVisit.getAncDate());
            record.setUpdatedBy(ancVisit.getCreatedBy());
            record.setStartDate(ancVisit.getAncDate());
            record.setEndDate(ancVisit.getAncDate());
            record.setBenId(ancVisit.getBenId());
            record.setAshaId(userId);
            record.setAmount(Long.valueOf(incentiveActivity.getRate()));
            recordRepo.save(record);
        }

    }

    /**
     * Utprerona (Assam) Maternal Health S.No. 16 "ASHA incentive for ANC registration within 1st
     * Trimester": eligible when the ANC visit is within 12 weeks of LMP, counted on the ANC visit
     * date, so the incentive falls in the month of the ANC visit (not the LMP month and not the
     * month the visit was synced). Paid once per pregnancy: a record of the same ASHA and
     * beneficiary from LMP up to 300 days later (old records were dated on LMP) blocks a repeat.
     */
    private void recordAncFirstTRIMIncentive(IncentiveActivity incentiveActivity, ANCVisit ancVisit) {
        Integer userId = userRepo.getUserIdByName(ancVisit.getCreatedBy());

        if (userId == null || ancVisit.getAncDate() == null || ancVisit.getLmpDate() == null) {
            return;
        }

        LocalDate ancLocalDate = ancVisit.getAncDate().toLocalDateTime().toLocalDate();
        LocalDate lmpLocalDate = ancVisit.getLmpDate().toLocalDateTime().toLocalDate();

        long weeksBetween = ChronoUnit.WEEKS.between(lmpLocalDate, ancLocalDate);

        if (weeksBetween < 0 || weeksBetween >= 12) {
            return;
        }

        Timestamp pregnancyStart = Timestamp.valueOf(lmpLocalDate.atStartOfDay());
        Timestamp pregnancyEnd = Timestamp.valueOf(lmpLocalDate.plusDays(300).atStartOfDay());
        if (recordRepo.countRecordsOfBenInPeriod(incentiveActivity.getId(), ancVisit.getBenId(), userId,
                pregnancyStart, pregnancyEnd) > 0) {
            return;
        }

        Timestamp ancDate = Timestamp.valueOf(ancLocalDate.atStartOfDay());
        IncentiveActivityRecord record = new IncentiveActivityRecord();
        record.setActivityId(incentiveActivity.getId());
        record.setCreatedDate(ancDate);
        record.setCreatedBy(ancVisit.getCreatedBy());
        record.setUpdatedDate(ancDate);
        record.setUpdatedBy(ancVisit.getCreatedBy());
        record.setStartDate(ancDate);
        record.setEndDate(ancDate);
        record.setBenId(ancVisit.getBenId());
        record.setAshaId(userId);
        record.setAmount(Long.valueOf(incentiveActivity.getRate()));
        recordRepo.save(record);
    }

    private void recordFullAncIncentive(IncentiveActivity incentiveActivity, ANCVisit ancVisit) {
        Integer userId = userRepo.getUserIdByName(ancVisit.getCreatedBy());
        if (userId == null) {
            return;
        }
        IncentiveActivityRecord existRecord = recordRepo.findRecordByActivityIdCreatedDateBenId(
                incentiveActivity.getId(),
                ancVisit.getAncDate(),
                ancVisit.getBenId(),userId
        );


        if (existRecord != null) {
            return;
        }

        IncentiveActivityRecord record = new IncentiveActivityRecord();
        record.setActivityId(incentiveActivity.getId());
        record.setCreatedDate(ancVisit.getAncDate());
        record.setCreatedBy(ancVisit.getCreatedBy());
        record.setUpdatedDate(ancVisit.getAncDate());
        record.setUpdatedBy(ancVisit.getCreatedBy());
        record.setStartDate(ancVisit.getAncDate());
        record.setEndDate(ancVisit.getAncDate());
        record.setBenId(ancVisit.getBenId());
        record.setAshaId(userId);
        record.setAmount(Long.valueOf(incentiveActivity.getRate()));
        recordRepo.save(record);
    }

    public void sendAncDueTomorrowNotifications(String ashaId) {
        try {
            GetBenRequestHandler request = new GetBenRequestHandler();
            request.setAshaId(Integer.valueOf(ashaId));
            request.setFromDate(Timestamp.valueOf(LocalDate.now().plusDays(1).atStartOfDay())); // Tomorrow at 00:00:00
            request.setToDate(Timestamp.valueOf(LocalDate.now().plusDays(1).atTime(LocalTime.MAX))); // Tomorrow at 23:59:59.999999999


            List<ANCVisitDTO> ancList = getANCVisits(request);

            if (ancList != null) {
                for (ANCVisitDTO anc : ancList) {
                    if (anc.getAncDate() != null && anc.getAncDate().toLocalDateTime().toLocalDate().isEqual(LocalDate.now().plusDays(1))) {
                        String ancType = anc.getAbortionType(); // ANC1, ANC2, etc.
                        String body = "Reminder: Scheduled ANC check-up (" + ancType + ") is due tomorrow.";
                        String redirectPath = "/work-plan/anc/" + ancType.toLowerCase();
                        String appType = "FLW_APP"; // or "ASHAA_APP", based on user type
                        String topic = "All"; // or some user/topic identifier
                        String title = "ANC Reminder";


                    }
                }
            }

        } catch (Exception e) {
            logger.error("Error in sending ANC reminder notifications: {}", e.getMessage());
        }
    }


}
