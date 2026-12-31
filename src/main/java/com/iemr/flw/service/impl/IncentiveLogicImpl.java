package com.iemr.flw.service.impl;

import com.iemr.flw.domain.iemr.IncentiveActivity;
import com.iemr.flw.domain.iemr.IncentiveActivityRecord;
import com.iemr.flw.masterEnum.GroupName;
import com.iemr.flw.masterEnum.StateCode;
import com.iemr.flw.repo.identity.BeneficiaryRepo;
import com.iemr.flw.repo.iemr.EligibleCoupleRegisterRepo;
import com.iemr.flw.repo.iemr.IFAFormSubmissionRepository;
import com.iemr.flw.repo.iemr.IncentiveRecordRepo;
import com.iemr.flw.repo.iemr.IncentivesRepo;
import com.iemr.flw.repo.iemr.UserServiceRoleRepo;
import com.iemr.flw.service.IncentiveLogicService;
import com.iemr.flw.service.UserService;
import com.iemr.flw.utils.JwtUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.Date;
import java.util.List;

@Service
public class IncentiveLogicImpl implements IncentiveLogicService {

    private static final Logger logger = LoggerFactory.getLogger(IncentiveLogicImpl.class);

    @Autowired
    private IncentivesRepo incentivesRepo;

    @Autowired
    private IncentiveRecordRepo incentiveRecordRepo;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private UserService userService;

    @Autowired
    private UserServiceRoleRepo userServiceRoleRepo;

    @Autowired
    private BeneficiaryRepo beneficiaryRepo;

    @Autowired
    private EligibleCoupleRegisterRepo eligibleCoupleRegisterRepo;

    @Autowired
    private IFAFormSubmissionRepository ifaFormSubmissionRepository;

    @Override
    public IncentiveActivityRecord incentiveForLeprosyPaucibacillaryConfirmed(
            Long benId,
            Date treatmentStartDate,
            Date treatmentEndDate,
            Integer userId) {

        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "NLEP_PB_TREATMENT";

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.UMBRELLA_PROGRAMMES.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check NLEP_PB_TREATMENT Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForTbPreventiveFollowUp(Long benId, Timestamp treatmentStartDate, Timestamp treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "TPT_PROVIDING";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentStartDate,
                        userId);
            }

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.UMBRELLA_PROGRAMMES.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check TB Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForTbSuspected(Long benId, Timestamp treatmentStartDate, Timestamp treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "INFORMANT_INCENTIVE";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check Tb Suspected Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForLeprosyMultibacillaryConfirmed(
            Long benId,
            Date treatmentStartDate,
            Date treatmentEndDate,
            Integer userId) {

        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "NLEP_MB_TREATMENT";

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.UMBRELLA_PROGRAMMES.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check NLEP_MB_TREATMENT Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForVhndMeeting(Long benId, Date treatmentStartDate, Date treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "VHND_PARTICIPATION";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check VHND_PARTICIPATION Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForClusterMeeting(Long benId, Date treatmentStartDate, Date treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "CLUSTER_MEETING";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check CLUSTER_MEETING Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForAttendingVhsnc(Long benId, Date treatmentStartDate, Date treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "VHSNC_MEETING";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check VHSNC_MEETING Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForChildBirthGap(Long benId, Date treatmentStartDate, Date treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "FP_DELAY_2Y";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check FP_DELAY_2Y Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForEyeSurgeyReferGovtHospital(Long benId, Timestamp treatmentStartDate, Timestamp treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "NPCB_GOVT_CATARACT";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.UMBRELLA_PROGRAMMES.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check Eye surgery Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForEyeSurgeyReferPrivateHospital(Long benId, Timestamp treatmentStartDate, Timestamp treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "NPCB_PRIVATE_CATARACT";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.UMBRELLA_PROGRAMMES.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check Eye surgery Incentive Exception: ", e);
            return null;
        }
    }



    @Override
    public IncentiveActivityRecord incentiveForGiveingIFA(Long benId, Timestamp treatmentStartDate, Timestamp treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "NIPI_CHILDREN";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentStartDate,
                        userId);
            }

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                // AMM-2606: monthly, once per ASHA, when >= 50% of eligible children got IFA
                return nipiChildrenMonthly(activityName, treatmentStartDate, userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check IFA Exception: ", e);
            return null;
        }    }

    /**
     * NATIONAL_IRON_PLUS for Assam (AMM-2605): Rs. rate (50) once a month per ASHA, in the month of
     * the iron tablet distribution, when distinct women given iron tablets that month / eligible
     * couples registered by her up to the month end * 100 >= 25. A zero denominator gives no
     * claim. The record has benId 0, start = first and end = last day of the month.
     */
    @Override
    public IncentiveActivityRecord nationalIronPlusMonthly(Integer userId, java.time.LocalDate dayOfMonth) {
        try {
            if (userId == null || dayOfMonth == null) {
                return null;
            }
            Integer stateCode = userService.getUserDetail(userId).getStateId();
            if (!Integer.valueOf(StateCode.AM.getStateCode()).equals(stateCode)) {
                return null;
            }
            IncentiveActivity activity = incentivesRepo.findIncentiveMasterByNameAndGroup(
                    "NATIONAL_IRON_PLUS", GroupName.CHILD_HEALTH.getDisplayName());
            if (activity == null) {
                // the Assam master may keep it in another group (e.g. Eligible Couple / Family Planning)
                List<IncentiveActivity> byState = incentivesRepo.findActiveByNameAndState(
                        "NATIONAL_IRON_PLUS", StateCode.AM.getStateCode());
                activity = byState.isEmpty() ? null : byState.get(0);
            }
            if (activity == null) {
                logger.info("No active NATIONAL_IRON_PLUS activity in the incentive master for Assam");
                return null;
            }
            java.time.LocalDate monthStart = dayOfMonth.withDayOfMonth(1);
            java.time.LocalDate monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth());
            java.time.LocalDate nextMonthStart = monthStart.plusMonths(1);
            Timestamp startTs = Timestamp.valueOf(monthStart.atStartOfDay());

            IncentiveActivityRecord existing = incentiveRecordRepo.findRecordByActivityIdCreatedDateBenId(
                    activity.getId(), startTs, 0L, userId);
            if (existing != null) {
                return existing;
            }
            String userName = userServiceRoleRepo.getUserNamedByUserId(userId);
            if (userName == null) {
                return null;
            }
            Long den = eligibleCoupleRegisterRepo.countEligibleCouplesUpTo(userName, nextMonthStart);
            long denominator = den == null ? 0L : den;
            if (denominator <= 0) {
                logger.info("NATIONAL_IRON_PLUS: no eligible couples for asha {} up to {}", userId, monthEnd);
                return null;
            }
            Long num = ifaFormSubmissionRepository.countWomenGivenIronInMonth(userId, monthStart, nextMonthStart);
            long numerator = num == null ? 0L : num;
            double coverage = numerator * 100.0 / denominator;
            logger.info("NATIONAL_IRON_PLUS: asha {} month {} women given iron {} / eligible couples {} = {}%",
                    userId, monthStart, numerator, denominator, coverage);
            if (coverage < 25.0) {
                return null;
            }
            return saveIncentive(activity, 0L, startTs, Timestamp.valueOf(monthEnd.atStartOfDay()), userId);
        } catch (Exception e) {
            logger.error("National Iron Plus incentive failed for asha {}: {}", userId, e.getMessage(), e);
            return null;
        }
    }

    /**
     * NIPI_CHILDREN for Assam (AMM-2606): Rs. rate (100) once a month per ASHA, in the month of the
     * IFA provision date, when children given an IFA bottle that month / eligible children 6-59
     * months registered by her * 100 >= 50. A zero denominator gives no claim. The record has
     * benId 0, start = first and end = last day of the month.
     */
    private IncentiveActivityRecord nipiChildrenMonthly(String activityName, Timestamp provisionDate, Integer userId) {
        if (provisionDate == null || userId == null) {
            return null;
        }
        IncentiveActivity activity = incentivesRepo.findIncentiveMasterByNameAndGroup(
                activityName, GroupName.CHILD_HEALTH.getDisplayName());
        if (activity == null) {
            logger.info("No IncentiveActivity found for name: {} and group: {}", activityName,
                    GroupName.CHILD_HEALTH.getDisplayName());
            return null;
        }
        java.time.LocalDate monthStart = provisionDate.toLocalDateTime().toLocalDate().withDayOfMonth(1);
        java.time.LocalDate monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth());
        java.time.LocalDate nextMonthStart = monthStart.plusMonths(1);
        Timestamp startTs = Timestamp.valueOf(monthStart.atStartOfDay());

        IncentiveActivityRecord existing = incentiveRecordRepo.findRecordByActivityIdCreatedDateBenId(
                activity.getId(), startTs, 0L, userId);
        if (existing != null) {
            return existing;
        }
        String userName = userServiceRoleRepo.getUserNamedByUserId(userId);
        if (userName == null) {
            logger.warn("NIPI_CHILDREN: user name not found for user {}", userId);
            return null;
        }
        Long den = beneficiaryRepo.countChildren6To59Months(userName, monthStart, monthEnd);
        long denominator = den == null ? 0L : den;
        if (denominator <= 0) {
            logger.info("NIPI_CHILDREN: no eligible children 6-59 months for asha {} in {}", userId, monthStart);
            return null;
        }
        Long num = beneficiaryRepo.countChildren6To59MonthsGivenIfa(userId, monthStart, monthEnd, nextMonthStart);
        long numerator = num == null ? 0L : num;
        double coverage = numerator * 100.0 / denominator;
        logger.info("NIPI_CHILDREN: asha {} month {} children given IFA {} / eligible {} = {}%",
                userId, monthStart, numerator, denominator, coverage);
        if (coverage < 50.0) {
            return null;
        }
        return saveIncentive(activity, 0L, startTs, Timestamp.valueOf(monthEnd.atStartOfDay()), userId);
    }

    @Override
    public IncentiveActivityRecord incentiveForTbFollowUpIsDrTb(Long benId, Timestamp treatmentStartDate, Timestamp treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "DRTB_TREATMENT";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentStartDate,
                        userId);
            }

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.UMBRELLA_PROGRAMMES.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check TB Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForTbFollowUp(Long benId, Timestamp treatmentStartDate, Timestamp treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "DSTB_TREATMENT";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentStartDate,
                        userId);
            }

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.UMBRELLA_PROGRAMMES.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check TB Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForMalariaFollowUp(Long benId, Timestamp treatmentStartDate, Timestamp treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "NVBDCP_MALARIA_TREATMENT";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentStartDate,
                        userId);
            }

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                // Paid per case once the treatment (3 days) is completed, in the month of the
                // treatment completion date.
                if (treatmentEndDate == null) {
                    logger.info("Malaria treatment of ben {} not completed yet, no incentive", benId);
                    return null;
                }
                return processIncentive(
                        activityName,
                        GroupName.UMBRELLA_PROGRAMMES.getDisplayName(),
                        benId,
                        treatmentEndDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check Eye surgery Incentive Exception: ", e);
            return null;
        }
    }

    @Override
    public IncentiveActivityRecord incentiveForSecondChildGap(Long benId, Timestamp secondChildDob, Timestamp secondChildDob1, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "1st_2nd_CHILD_GAP";

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        secondChildDob,
                        secondChildDob1,
                        userId);
            }

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.FAMILY_PLANNING.getDisplayName(),
                        benId,
                        secondChildDob,
                        secondChildDob1,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check FP_DELAY_2Y Incentive Exception: ", e);
            return null;
        }
    }



    @Override
    public IncentiveActivityRecord incentiveForIdentificationLeprosy(Long benId, Date treatmentStartDate, Date treatmentEndDate, Integer userId) {
        try {
            Integer stateCode = userService.getUserDetail(userId).getStateId();

            if (stateCode == null) {
                logger.warn("State code is null for user: {}", userId);
                return null;
            }

            String activityName = "NLEP_CASE_DETECTION";

            if (stateCode.equals(StateCode.AM.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.UMBRELLA_PROGRAMMES.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            if (stateCode.equals(StateCode.CG.getStateCode())) {
                return processIncentive(
                        activityName,
                        GroupName.ACTIVITY.getDisplayName(),
                        benId,
                        treatmentStartDate,
                        treatmentEndDate,
                        userId);
            }

            // state not supported
            logger.info("No incentive mapping for stateCode: {}", stateCode);
            return null;

        } catch (Exception e) {
            logger.error("Check Leprosy Incentive Exception: ", e);
            return null;
        }
    }

    private IncentiveActivityRecord processIncentive(String activityName, String groupName, Long benId,
                                                     Date startDate, Date endDate, Integer userId) {
        try {
            IncentiveActivity activity = incentivesRepo.findIncentiveMasterByNameAndGroup(activityName, groupName);

            if (activity == null) {
                logger.info("No IncentiveActivity found for name: {} and group: {}", activityName, groupName);
                return null ;
            }

         return   saveIncentive(activity, benId, startDate, endDate, userId);

        } catch (Exception e) {
            logger.error("Process Incentive Exception: ", e);
            return null;

        }
    }

    private IncentiveActivityRecord saveIncentive(
            IncentiveActivity activity,
            Long benId,
            Date startDate,
            Date endDate,
            Integer userId) {

        try {
            String userName = userServiceRoleRepo.getUserNamedByUserId(userId);

            if (activity == null || benId == null || startDate == null || endDate == null) {
                logger.warn("Invalid input for saving incentive");
                return null;
            }

            Timestamp startTimestamp = new Timestamp(startDate.getTime());
            Timestamp endTimestamp = new Timestamp(endDate.getTime());


            // 🔍 duplicate check
            IncentiveActivityRecord existing = incentiveRecordRepo
                    .findRecordByActivityIdCreatedDateBenId(
                            activity.getId(), startTimestamp, benId,userId);

            if (existing != null) {
                logger.info("Incentive already exists for benId: {}, activityId: {}",
                        benId, activity.getId());
                return existing;
            }

            // 🆕 create record
            IncentiveActivityRecord record = new IncentiveActivityRecord();
            record.setActivityId(activity.getId());
            record.setCreatedDate(startTimestamp);
            record.setUpdatedDate(startTimestamp);
            record.setStartDate(startTimestamp);
            record.setEndDate(endTimestamp);
            record.setCreatedBy(userName);
            record.setUpdatedBy(userName);
            record.setBenId(benId);
            record.setAshaId(userId);
            record.setAmount(Long.valueOf(activity.getRate()));

            record = incentiveRecordRepo.save(record);

            logger.info("Incentive saved successfully for benId: {}", benId);

            return record;

        } catch (Exception e) {
            logger.error("Error Incentive Exception: ", e);
            return null;
        }
    }

}
