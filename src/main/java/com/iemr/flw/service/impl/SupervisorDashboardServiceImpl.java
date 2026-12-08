package com.iemr.flw.service.impl;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import com.google.gson.Gson;
import com.iemr.flw.domain.iemr.IncentiveActivity;
import com.iemr.flw.domain.iemr.IncentiveActivityRecord;
import com.iemr.flw.dto.iemr.*;
import com.iemr.flw.dto.iemr.Period;
import com.iemr.flw.masterEnum.IncentiveApprovalStatus;
import com.iemr.flw.masterEnum.StateCode;
import com.iemr.flw.repo.iemr.*;
import com.iemr.flw.service.NotificationService;
import com.iemr.flw.service.UserService;
import com.iemr.flw.utils.JwtUtil;
import org.json.JSONArray;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.iemr.flw.service.SupervisorDashboardService;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SupervisorDashboardServiceImpl implements SupervisorDashboardService {

    private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

    @Autowired
    private SupervisorDashboardRepo dashboardRepo;

    @Autowired
    private AshaSupervisorLoginRepo ashaSupervisorLoginRepo;

    @Autowired
    private FacilityLoginRepo facilityLoginRepo;

    @Autowired
    private IncentiveRecordRepo incentiveRecordRepo;

    @Autowired
    private IncentivesRepo incentivesRepo;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private UserService userService;

    @Autowired
    EmployeeMasterRepo employeeMasterRepo;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private UtpreronaPaymentIntegrationImpl paymentService;

    @Override
    public String getSupervisorDashboard(Integer supervisorUserID, Integer month, Integer year,Integer facilityId) {
        JSONObject result = new JSONObject();
        Integer stateId = userService.getUserDetail(supervisorUserID).getStateId();
        String rollName = userService.getUserDetail(supervisorUserID).getRoleName();

        LocalDate today = LocalDate.now();


        // 1. Supervisor user details
        List<Object[]> supervisorRows = dashboardRepo.getSupervisorUserDetails(supervisorUserID);
        if (supervisorRows != null && !supervisorRows.isEmpty()) {
            Object[] sRow = supervisorRows.get(0);
            JSONObject supervisor = new JSONObject();
            supervisor.put("userId", sRow[0]);
            supervisor.put("fullName", fullName(sRow[1], sRow[2]));
            supervisor.put("employeeId", str(sRow[3]).isEmpty() ? JSONObject.NULL : str(sRow[3]));
            supervisor.put("mobile", str(sRow[4]).isEmpty() ? JSONObject.NULL : str(sRow[4]));
            supervisor.put("gender", str(sRow[5]).isEmpty() ? JSONObject.NULL : str(sRow[5]));
            result.put("supervisor", supervisor);
        }
        logger.info("Supervisor id"+supervisorUserID);

        // 2. Get all ASHAs with facility info
        logger.info("Fetching ASHA details for supervisorUserID: {}", supervisorUserID);


        LocalDate dueDate = LocalDate.of(year, month, 1)
                .plusMonths(1)
                .withDayOfMonth(5);

        boolean isOverDue =
                (rollName.equalsIgnoreCase("ANM") || rollName.equalsIgnoreCase("ASHA Supervisor"))
                        && today.isAfter(dueDate);


        List<Object[]> ashaRows;

        if ("ANM".equalsIgnoreCase(rollName) || "CHO".equalsIgnoreCase(rollName)) {
            if(facilityId.equals(0)){
                List<Integer> facilityIDs =
                        facilityLoginRepo.getUserFacilityIDs(supervisorUserID);

                ashaRows =
                        facilityLoginRepo.getAshaListByFacilities(facilityIDs);
            }else {


                ashaRows = facilityLoginRepo.getAshaListByFacilities(
                        Collections.singletonList(facilityId));
            }


        } else {
             if(facilityId.equals(0)){
                 List<Integer> facilityIDs =
                         facilityLoginRepo.getUserFacilityIDs(supervisorUserID);

                 ashaRows =
                         facilityLoginRepo.getAshaListByFacilities(facilityIDs);
             }else {
                 ashaRows = facilityLoginRepo.getAshaListByFacilities(
                         Collections.singletonList(facilityId));
             }


        }

        if (ashaRows == null || ashaRows.isEmpty()) {
            logger.warn("No ASHA records found for supervisorUserID: {}", supervisorUserID);

            result.put("totalAshaCount", 0);
            result.put("incentiveSummary", buildEmptyIncentiveSummary());
            result.put("facilities", new JSONArray());

            logger.info("Returning empty dashboard response for supervisorUserID: {}", supervisorUserID);

            return result.toString();
        }



        // Collect distinct facility IDs and ASHA IDs

        logger.info("Processing {} ASHA records", ashaRows.size());

        Set<Integer> facilityIDSet = new HashSet<>();
        Set<Integer> ashaIDSet = new HashSet<>();

        for (Object[] row : ashaRows) {

            logger.info("Complete Row: {}", Arrays.toString(row));

            for (int i = 0; i < row.length; i++) {
                logger.info("row[{}] = {} ({})",
                        i,
                        row[i],
                        row[i] != null ? row[i].getClass().getName() : "null");
            }


            if (row[4] != null)
                facilityIDSet.add((Integer) row[4]);

            if (row[0] != null)
                ashaIDSet.add((Integer) row[0]);

        }

        List<Integer> facilityIDs = new ArrayList<>(facilityIDSet);
        List<Integer> ashaIDs = new ArrayList<>(ashaIDSet);

        logger.info("Facility IDs: {}", facilityIDs);
        logger.info("ASHA IDs: {}", ashaIDs);
        result.put("totalAshaCount", ashaIDs.size());

        // 3. Location from first facility
        List<Object[]> facilityRows = dashboardRepo.getFacilityDetails(facilityIDs);
        if (facilityRows != null && !facilityRows.isEmpty()) {
            Object[] fRow = facilityRows.get(0);
            JSONObject location = new JSONObject();
            location.put("state", str(fRow[2]));
            location.put("district", str(fRow[3]));
            location.put("blockOrUlb", str(fRow[4]));
            location.put("locationType", str(fRow[5]));
            result.put("location", location);
        }

        // 4. Build village map (facilityID -> villages)
        Map<Integer, List<JSONObject>> villageMap = new HashMap<>();
        List<Object[]> villageRows = dashboardRepo.getVillagesForFacilities(facilityIDs);
        if (villageRows != null) {
            for (Object[] vRow : villageRows) {
                Integer facID = (Integer) vRow[0];
                JSONObject village = new JSONObject();
                village.put("villageId", vRow[1]);
                village.put("villageName", str(vRow[2]));
                villageMap.computeIfAbsent(facID, k -> new ArrayList<>()).add(village);
            }
        }

        // 5. Get incentive status per ASHA (verified, rejected, pending, totalAmount)
        long overallVerified = 0, overallRejected = 0, overallPending = 0, overallOverDue =0;
        long overallUnclaimed = 0;

        try {
            logger.info("Month: {}", month);
            logger.info("Year: {}", year);

            LocalDate startLocalDate = LocalDate.of(year, month, 1);
            LocalDate endLocalDate = startLocalDate.plusMonths(1);

            logger.info("startLocalDate {}", startLocalDate);
            logger.info("endLocalDate {}", endLocalDate);

            Timestamp startDate = Timestamp.valueOf(startLocalDate.atStartOfDay());
            Timestamp endDate = Timestamp.valueOf(endLocalDate.atStartOfDay());
            logger.info("Asha ID" + ashaIDs);

            if(stateId.equals(StateCode.AM.getStateCode())){
                List<Object[]> statusRows = dashboardRepo.getIncentiveStatusByAshaIds(ashaIDs, startDate, endDate);
                if (statusRows != null) {
                    for (Object[] sRow : statusRows) {
                        // AM: Verified = 101 + 105 (ASHA Supervisor approval sets 105 on default activities)
                        long verified = ((Number) sRow[5]).longValue();
                        long rejected = ((Number) sRow[3]).longValue();
                        long pending = ((Number) sRow[4]).longValue();

                        if (verified > 0) overallVerified += 1;
                        if (rejected > 0) overallRejected += 1;
                        if (pending > 0) overallPending += 1;
                    }
                }
                List<Object[]> unclaimedRows = dashboardRepo.getUnclaimedCountByAshaIds(ashaIDs, startDate, endDate);
                if (unclaimedRows != null) {
                    for (Object[] uRow : unclaimedRows) {
                        long count = ((Number) uRow[1]).longValue();
                        if (count > 0) overallUnclaimed += 1;
                    }
                }
            }else if (stateId.equals(StateCode.CG.getStateCode())) {

            if ("ASHA Supervisor".equalsIgnoreCase(rollName)) {

                List<Object[]> statusRows =
                        dashboardRepo.getDefaultIncentiveStatusByAshaIds(
                                ashaIDs,
                                startDate,
                                endDate
                        );

                if (statusRows != null) {
                    for (Object[] statusRow : statusRows) {

                        long verified = statusRow[5] != null
                                ? ((Number) statusRow[5]).longValue()
                                : 0L;

                        long rejected = statusRow[3] != null
                                ? ((Number) statusRow[3]).longValue()
                                : 0L;

                        long pending = statusRow[4] != null
                                ? ((Number) statusRow[4]).longValue()
                                : 0L;

                        if (verified > 0) {
                            overallVerified++;
                        }

                        if (rejected > 0) {
                            overallRejected++;
                        }

                        if (pending > 0) {
                            if (isOverDue) {
                                overallOverDue++;
                            } else {
                                overallPending++;
                            }
                        }
                    }
                }

                // ASHA Supervisor: only default unclaimed activities
                List<Object[]> unclaimedRows =
                        dashboardRepo.getDefaultUnclaimedCountByAshaIds(
                                ashaIDs,
                                startDate,
                                endDate
                        );

                if (unclaimedRows != null) {
                    for (Object[] unclaimedRow : unclaimedRows) {

                        Integer ashaId = unclaimedRow[0] != null
                                ? ((Number) unclaimedRow[0]).intValue()
                                : null;

                        long unclaimedCount = unclaimedRow[1] != null
                                ? ((Number) unclaimedRow[1]).longValue()
                                : 0L;

                        logger.info(
                                "Supervisor unclaimed count: ashaId={}, count={}",
                                ashaId,
                                unclaimedCount
                        );

                        if (unclaimedCount > 0) {
                            overallUnclaimed++;
                        }
                    }
                }

            } else if ("ANM".equalsIgnoreCase(rollName)
                    || "CHO".equalsIgnoreCase(rollName)) {

                List<Object[]> statusRows =
                        dashboardRepo.getIncentiveStatusByAshaIdsForAnm(
                                ashaIDs,
                                startDate,
                                endDate
                        );

                if (statusRows != null) {
                    for (Object[] statusRow : statusRows) {

                        long verified = statusRow[2] != null
                                ? ((Number) statusRow[2]).longValue()
                                : 0L;

                        long rejected = statusRow[3] != null
                                ? ((Number) statusRow[3]).longValue()
                                : 0L;

                        long pending = statusRow[5] != null
                                ? ((Number) statusRow[5]).longValue()
                                : 0L;

                        if (verified > 0) {
                            overallVerified++;
                        }

                        if (rejected > 0) {
                            overallRejected++;
                        }

                        if (pending > 0) {
                            if (isOverDue) {
                                overallOverDue++;
                            } else {
                                overallPending++;
                            }
                        }
                    }
                }

                // ANM/CHO: all unclaimed activities
                List<Object[]> unclaimedRows =
                        dashboardRepo.getUnclaimedCountByAshaIds(
                                ashaIDs,
                                startDate,
                                endDate
                        );

                if (unclaimedRows != null) {
                    for (Object[] unclaimedRow : unclaimedRows) {

                        Integer ashaId = unclaimedRow[0] != null
                                ? ((Number) unclaimedRow[0]).intValue()
                                : null;

                        long unclaimedCount = unclaimedRow[1] != null
                                ? ((Number) unclaimedRow[1]).longValue()
                                : 0L;

                        logger.info(
                                "ANM/CHO unclaimed count: ashaId={}, count={}",
                                ashaId,
                                unclaimedCount
                        );

                        if (unclaimedCount > 0) {
                            overallUnclaimed++;
                        }
                    }
                }
            }
        }


        } catch (Exception e) {
            logger.error("Error fetching incentive status: " + e.getMessage(), e);

        }



        // Overall incentive summary across all ASHAs
        JSONObject overallSummary = new JSONObject();
        overallSummary.put("verified", overallVerified);
        overallSummary.put("rejected", overallRejected);
        overallSummary.put("pending", overallPending);
        overallSummary.put("overDue", overallOverDue);
        overallSummary.put("unclaimed", overallUnclaimed);
        result.put("incentiveSummary", overallSummary);

        // 7. Build facilities array with nested ASHAs
        Map<Integer, List<Object[]>> ashasByFacility = new HashMap<>();
        for (Object[] row : ashaRows) {
            Integer facID = (Integer) row[4];
            ashasByFacility.computeIfAbsent(facID, k -> new ArrayList<>()).add(row);
        }

        Map<Integer, Object[]> facilityDetailsMap = new HashMap<>();
        if (facilityRows != null) {
            for (Object[] fRow : facilityRows) {
                facilityDetailsMap.put((Integer) fRow[0], fRow);
            }
        }

        JSONArray facilitiesArray = new JSONArray();
        for (Integer facID : facilityIDs) {
            JSONObject facility = new JSONObject();
            facility.put("facilityId", facID);

            Object[] fDetails = facilityDetailsMap.get(facID);
            if (fDetails != null) {
                facility.put("facilityName", str(fDetails[1]));
                facility.put("facilityType", str(fDetails[6]));
            }


            // ASHAs at this facility
            JSONArray ashasArray = new JSONArray();
            List<Object[]> facAshaRows = ashasByFacility.get(facID);
            if (facAshaRows != null) {
                for (Object[] row : facAshaRows) {
                    Integer ashaId = (Integer) row[0];
                    JSONObject asha = new JSONObject();
                    asha.put("userId", ashaId);
                    asha.put("fullName", fullName(row[1], row[2]));
                    asha.put("employeeId", str(row[6]).isEmpty() ? JSONObject.NULL : str(row[6]));
                    asha.put("mobile", str(row[7]).isEmpty() ? JSONObject.NULL : str(row[7]));

                    ashasArray.put(asha);
                }
            }

            facility.put("ashaCount", ashasArray.length());
            facilitiesArray.put(facility);
        }

        result.put("facilities", facilitiesArray);
        return result.toString();
    }



    @Override
    public String getSupervisorSubCenter(Integer supervisorUserID, Integer month, Integer year) {
        JSONObject result = new JSONObject();
        Integer stateId = userService.getUserDetail(supervisorUserID).getStateId();
        String rollName = userService.getUserDetail(supervisorUserID).getRoleName();


        // 1. Supervisor user details
        List<Object[]> supervisorRows = dashboardRepo.getSupervisorUserDetails(supervisorUserID);
        if (supervisorRows != null && !supervisorRows.isEmpty()) {
            Object[] sRow = supervisorRows.get(0);
            JSONObject supervisor = new JSONObject();
            supervisor.put("userId", sRow[0]);
            supervisor.put("fullName", fullName(sRow[1], sRow[2]));
            supervisor.put("employeeId", str(sRow[3]).isEmpty() ? JSONObject.NULL : str(sRow[3]));
            supervisor.put("mobile", str(sRow[4]).isEmpty() ? JSONObject.NULL : str(sRow[4]));
            supervisor.put("gender", str(sRow[5]).isEmpty() ? JSONObject.NULL : str(sRow[5]));
            result.put("supervisor", supervisor);
        }
        logger.info("Supervisor id"+supervisorUserID);

        // 2. Get all ASHAs with facility info
        logger.info("Fetching ASHA details for supervisorUserID: {}", supervisorUserID);


        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));

        LocalDate dueDate = LocalDate.of(year, month, 1)
                .plusMonths(1)
                .withDayOfMonth(5);

        boolean isOverDue =
                "ASHA Supervisor".equalsIgnoreCase(rollName)
                        && today.isAfter(dueDate);


        List<Object[]> ashaRows;

        if ("ANM".equalsIgnoreCase(rollName) || "CHO".equalsIgnoreCase(rollName)) {
            List<Integer> facilityIDs =
                    facilityLoginRepo.getUserFacilityIDs(supervisorUserID);

            ashaRows =
                    facilityLoginRepo.getAshaListByFacilities(facilityIDs);


        } else {
            ashaRows =
                    dashboardRepo.getAshasWithFacilityInfo(supervisorUserID);


        }

        if (ashaRows == null || ashaRows.isEmpty()) {
            logger.warn("No ASHA records found for supervisorUserID: {}", supervisorUserID);

            result.put("totalAshaCount", 0);
            result.put("incentiveSummary", buildEmptyIncentiveSummary());
            result.put("facilities", new JSONArray());

            logger.info("Returning empty dashboard response for supervisorUserID: {}", supervisorUserID);

            return result.toString();
        }



        // Collect distinct facility IDs and ASHA IDs

        logger.info("Processing {} ASHA records", ashaRows.size());

        Set<Integer> facilityIDSet = new HashSet<>();
        Set<Integer> ashaIDSet = new HashSet<>();

        for (Object[] row : ashaRows) {

            logger.info("Complete Row: {}", Arrays.toString(row));

            for (int i = 0; i < row.length; i++) {
                logger.info("row[{}] = {} ({})",
                        i,
                        row[i],
                        row[i] != null ? row[i].getClass().getName() : "null");
            }


            if (row[4] != null)
                facilityIDSet.add((Integer) row[4]);

            if (row[0] != null)
                ashaIDSet.add((Integer) row[0]);

        }

        List<Integer> facilityIDs = new ArrayList<>(facilityIDSet);
        List<Integer> ashaIDs = new ArrayList<>(ashaIDSet);

        logger.info("Facility IDs: {}", facilityIDs);
        logger.info("ASHA IDs: {}", ashaIDs);
        result.put("totalAshaCount", ashaIDs.size());

        // 3. Location from first facility
        List<Object[]> facilityRows = dashboardRepo.getFacilityDetails(facilityIDs);
        if (facilityRows != null && !facilityRows.isEmpty()) {
            Object[] fRow = facilityRows.get(0);
            JSONObject location = new JSONObject();
            location.put("state", str(fRow[2]));
            location.put("district", str(fRow[3]));
            location.put("blockOrUlb", str(fRow[4]));
            location.put("locationType", str(fRow[5]));
            result.put("location", location);
        }

        // 4. Build village map (facilityID -> villages)
        Map<Integer, List<JSONObject>> villageMap = new HashMap<>();
        List<Object[]> villageRows = dashboardRepo.getVillagesForFacilities(facilityIDs);
        if (villageRows != null) {
            for (Object[] vRow : villageRows) {
                Integer facID = (Integer) vRow[0];
                JSONObject village = new JSONObject();
                village.put("villageId", vRow[1]);
                village.put("villageName", str(vRow[2]));
                villageMap.computeIfAbsent(facID, k -> new ArrayList<>()).add(village);
            }
        }

        // 5. Get incentive status per ASHA (verified, rejected, pending, totalAmount)
        long overallVerified = 0, overallRejected = 0, overallPending = 0, overallOverDue =0;
        long overallUnclaimed = 0;

        try {
            logger.info("Month: {}", month);
            logger.info("Year: {}", year);

            LocalDate startLocalDate = LocalDate.of(year, month, 1);
            LocalDate endLocalDate = startLocalDate.plusMonths(1);

            logger.info("startLocalDate {}", startLocalDate);
            logger.info("endLocalDate {}", endLocalDate);

            Timestamp startDate = Timestamp.valueOf(startLocalDate.atStartOfDay());
            Timestamp endDate = Timestamp.valueOf(endLocalDate.atStartOfDay());
            logger.info("Asha ID" + ashaIDs);

            if(stateId.equals(StateCode.AM.getStateCode())){
                List<Object[]> statusRows = dashboardRepo.getIncentiveStatusByAshaIds(ashaIDs, startDate, endDate);
                if (statusRows != null) {
                    for (Object[] sRow : statusRows) {
                        // AM: Verified = 101 + 105 (ASHA Supervisor approval sets 105 on default activities)
                        long verified = ((Number) sRow[5]).longValue();
                        long rejected = ((Number) sRow[3]).longValue();
                        long pending = ((Number) sRow[4]).longValue();

                        if (verified > 0) overallVerified += 1;
                        if (rejected > 0) overallRejected += 1;
                        if (pending > 0) overallPending += 1;
                    }
                }
                List<Object[]> unclaimedRows = dashboardRepo.getUnclaimedCountByAshaIds(ashaIDs, startDate, endDate);
                if (unclaimedRows != null) {
                    for (Object[] uRow : unclaimedRows) {
                        long count = ((Number) uRow[1]).longValue();
                        if (count > 0) overallUnclaimed += 1;
                    }
                }
            }else  if(stateId.equals(StateCode.CG.getStateCode())){
                if("ASHA Supervisor".equalsIgnoreCase(rollName)){
                    List<Object[]> statusRows = dashboardRepo.getDefaultIncentiveStatusByAshaIds(ashaIDs, startDate, endDate);
                    logger.info(
                            "Supervisor dashboard: role={}, today={}, dueDate={}, " +
                                    "isOverDue={}, month={}, year={}, ashaIDs={}",
                            rollName,
                            today,
                            dueDate,
                            isOverDue,
                            month,
                            year,
                            ashaIDs
                    );

                    if (statusRows != null) {
                        for (Object[] statusRow : statusRows) {

                            Integer ashaId = statusRow[0] != null
                                    ? ((Number) statusRow[0]).intValue()
                                    : null;

                            long verified = statusRow[2] != null
                                    ? ((Number) statusRow[2]).longValue()
                                    : 0L;

                            long rejected = statusRow[3] != null
                                    ? ((Number) statusRow[3]).longValue()
                                    : 0L;

                            long pending = statusRow[4] != null
                                    ? ((Number) statusRow[4]).longValue()
                                    : 0L;

                            logger.info(
                                    "Supervisor status: ashaId={}, verified={}, rejected={}, " +
                                            "pending={}, isOverDue={}",
                                    ashaId,
                                    verified,
                                    rejected,
                                    pending,
                                    isOverDue
                            );

                            if (verified > 0) {
                                overallVerified++;
                            }

                            if (rejected > 0) {
                                overallRejected++;
                            }

                            if (pending > 0) {
                                if (isOverDue) {
                                    overallOverDue++;
                                } else {
                                    overallPending++;
                                }
                            }
                        }
                    }
                }else if("ANM".equalsIgnoreCase(rollName)){
                    List<Object[]> statusRows = dashboardRepo.getIncentiveStatusByAshaIdsForAnm(ashaIDs, startDate, endDate);
                    if (statusRows != null) {
                        for (Object[] sRow : statusRows) {
                            long verified = ((Number) sRow[2]).longValue();
                            long rejected = ((Number) sRow[3]).longValue();
                            long pending = ((Number) sRow[5]).longValue();

                            if (verified > 0) overallVerified += 1;
                            if (rejected > 0) overallRejected += 1;
                            if (pending > 0) {
                                if (isOverDue) {
                                    overallOverDue++;
                                } else {
                                    overallPending++;
                                }
                            }
                        }
                    }
                }

                List<Object[]> unclaimedRows = dashboardRepo.getUnclaimedCountByAshaIds(ashaIDs, startDate, endDate);
                if (unclaimedRows != null) {
                    for (Object[] uRow : unclaimedRows) {
                        long count = ((Number) uRow[1]).longValue();
                        if (count > 0) overallUnclaimed += 1;
                    }
                }
            }


        } catch (Exception e) {
            logger.error("Error fetching incentive status: " + e.getMessage(), e);

        }



        // Overall incentive summary across all ASHAs
        JSONObject overallSummary = new JSONObject();
        overallSummary.put("verified", overallVerified);
        overallSummary.put("rejected", overallRejected);
        overallSummary.put("pending", overallPending);
        overallSummary.put("overDue", overallOverDue);
        overallSummary.put("unclaimed", overallUnclaimed);
        result.put("incentiveSummary", overallSummary);

        // 7. Build facilities array with nested ASHAs
        Map<Integer, List<Object[]>> ashasByFacility = new HashMap<>();
        for (Object[] row : ashaRows) {
            Integer facID = (Integer) row[4];
            ashasByFacility.computeIfAbsent(facID, k -> new ArrayList<>()).add(row);
        }

        Map<Integer, Object[]> facilityDetailsMap = new HashMap<>();
        if (facilityRows != null) {
            for (Object[] fRow : facilityRows) {
                facilityDetailsMap.put((Integer) fRow[0], fRow);
            }
        }

        JSONArray facilitiesArray = new JSONArray();
        for (Integer facID : facilityIDs) {
            JSONObject facility = new JSONObject();
            facility.put("facilityId", facID);

            Object[] fDetails = facilityDetailsMap.get(facID);
            if (fDetails != null) {
                facility.put("facilityName", str(fDetails[1]));
                facility.put("facilityType", str(fDetails[6]));
            }


            // ASHAs at this facility
            JSONArray ashasArray = new JSONArray();
            List<Object[]> facAshaRows = ashasByFacility.get(facID);
            if (facAshaRows != null) {
                for (Object[] row : facAshaRows) {
                    Integer ashaId = (Integer) row[0];
                    JSONObject asha = new JSONObject();
                    asha.put("userId", ashaId);
                    asha.put("fullName", fullName(row[1], row[2]));
                    asha.put("employeeId", str(row[6]).isEmpty() ? JSONObject.NULL : str(row[6]));
                    asha.put("mobile", str(row[7]).isEmpty() ? JSONObject.NULL : str(row[7]));

                    ashasArray.put(asha);
                }
            }

            facility.put("ashaCount", ashasArray.length());
            facilitiesArray.put(facility);
        }

        result.put("facilities", facilitiesArray);
        return result.toString();
    }



        @Override
        public Map<String, Object> getAshasAtFacility(Integer supervisorId, Integer facilityId,
                                                      Integer month, Integer year, Integer approvalStatusID) {
        Integer supervisorstateCode = userService.getUserDetail(supervisorId).getStateId();
        List<Object[]> rows = null;
        LocalDate today = LocalDate.now();


        String roleName = userService.getUserDetail(supervisorId).getRoleName();

        LocalDate currentMonthStartDate = LocalDate.of(year, month, 1);
        LocalDate currentMonthendLocalDate = currentMonthStartDate.plusMonths(1);

        LocalDate dueDate = LocalDate.of(year, month, 1)
                .plusMonths(1)
                .withDayOfMonth(5);

            boolean isOverDue =
                    ("ANM".equalsIgnoreCase(roleName)
                            || "ASHA Supervisor".equalsIgnoreCase(roleName))
                            && today.isAfter(dueDate);


        logger.info("Login user role:"+ roleName);

        boolean isCurrentMonth =
                today.getYear() == year &&
                        today.getMonthValue() == month;
        logger.info("approvalStatusID:" + approvalStatusID);

        List<Object[]> superVisorRow = ashaSupervisorLoginRepo.getAllMappedAshas(supervisorId);

        List<Map<String, Object>> ashaList = new ArrayList<>();

        LocalDate startLocalDate = LocalDate.of(year, month, 1);
        LocalDate endLocalDate = startLocalDate.plusMonths(1);

        Timestamp startDate = Timestamp.valueOf(startLocalDate.atStartOfDay());
        Timestamp endDate = Timestamp.valueOf(endLocalDate.atStartOfDay());




        if ("ANM".equalsIgnoreCase(roleName) || "CHO".equalsIgnoreCase(roleName)) {
            logger.info("ANM:" + roleName);

            if (facilityId.equals(0)) {

                List<Integer> facilityIDs = facilityLoginRepo.getUserFacilityIDs(supervisorId);
                rows = facilityLoginRepo.getAshaListByFacilities(facilityIDs);

            } else {

                rows = facilityLoginRepo.getAshaListByFacilities(
                        Collections.singletonList(facilityId));

            }

        } else {
            logger.info("Other:" + roleName);

            if (facilityId.equals(0)) {
                if(supervisorstateCode.equals(StateCode.CG.getStateCode())){
                    if("ASHA Supervisor".equalsIgnoreCase(roleName)){
                        rows = ashaSupervisorLoginRepo.getAshasAtFacilityCg(
                                supervisorId, approvalStatusID, startDate, endDate);
                    }
                }else if(supervisorstateCode.equals(StateCode.AM.getStateCode())){
                    rows = ashaSupervisorLoginRepo.getAshasAtFacility(
                            supervisorId, approvalStatusID, startDate, endDate);
                }
            } else {
                if(supervisorstateCode.equals(StateCode.CG.getStateCode())){
                    if("ASHA Supervisor".equalsIgnoreCase(roleName)){
                        rows = ashaSupervisorLoginRepo.getAshasAtFacilityCg(
                                supervisorId, facilityId, approvalStatusID, startDate, endDate);
                    }
                }else if(supervisorstateCode.equals(StateCode.AM.getStateCode())){
                    rows = ashaSupervisorLoginRepo.getAshasAtFacility(
                            supervisorId, facilityId, approvalStatusID, startDate, endDate);
                }


            }

        }
        logger.info("Other:" + rows);


            long overallVerified = 0, overallRejected = 0, overallPending = 0 , overallUnclaimed=0 ,overallOverDue =0;

        String facilityName = "";
        String facilityType = "";
        Integer facilityID = null;

        for (Object[] row : superVisorRow) {
            facilityID = (Integer) row[3];
            facilityName = str(row[4]);
            facilityType = str(row[5]);
        }

        for (Object[] row : rows) {

            long pending = 0;
            long verified = 0;
            long rejected = 0;
            long unclaimedCount = 0;
            long overDue = 0;


            Map<String, Object> asha = new HashMap<>();

            Integer ashaId = ((Number) row[0]).intValue();
            logger.info("ASHA_ID"+ashaId);
            List<Object[]> countList =null;

            if(supervisorstateCode.equals(StateCode.CG.getStateCode())){

                if("ASHA Supervisor".equalsIgnoreCase(roleName)){
                    if(approvalStatusID.equals(106)){
                        countList = incentiveRecordRepo.getStatusUnclaimedCountByAshaId(ashaId, startDate, endDate);

                    }else {
                        countList = incentiveRecordRepo.getStatusCountByAshaIdOfDefaultActivity(ashaId, startDate, endDate);

                    }

                    logger.info("countList = {}", Arrays.deepToString(countList.toArray()));



                }else  if(("ANM".equalsIgnoreCase(roleName)  || "CHO".equalsIgnoreCase(roleName) )){
                    logger.info("ASHA_ID = {}", ashaId);
                    logger.info("Role = {}", roleName);

                    if(approvalStatusID.equals(106)){
                        countList = incentiveRecordRepo.getStatusUnclaimedCountByAshaId(ashaId, startDate, endDate);

                    }else {
                        countList = incentiveRecordRepo.getStatusCountByAshaIdANM(ashaId, startDate, endDate);

                    }


                    logger.info("Count List = {}", countList);

                }

            }else  if(supervisorstateCode.equals(StateCode.AM.getStateCode())){
                countList = incentiveRecordRepo.getStatusCountByAshaId(ashaId, startDate, endDate);

            }

            Long totalAmount = null;
            if (userService.getUserDetail(ashaId) != null) {
                Integer stateCode = userService.getUserDetail(ashaId).getStateId();
                if(stateCode.equals(StateCode.AM.getStateCode())){
                    totalAmount = incentiveRecordRepo.getTotalAmountByAsha(
                            ashaId, startDate, endDate, approvalStatusID, stateCode);
                }else if(stateCode.equals(StateCode.CG.getStateCode())){

                    if("ASHA Supervisor".equalsIgnoreCase(roleName)){
                        totalAmount = incentiveRecordRepo.getDefaultActivityTotalAmountByAsha(
                                ashaId, startDate, endDate, approvalStatusID, stateCode);

                    }else if("ANM".equalsIgnoreCase(roleName) || "CHO".equalsIgnoreCase(roleName) ){
                        totalAmount = incentiveRecordRepo.getTotalAmountByAsha(
                                ashaId, startDate, endDate, approvalStatusID, stateCode);
                    }

                }


            }
            Integer stateCode = userService.getUserDetail(ashaId).getStateId();


            List<IncentiveActivityRecord> incentiveActivityRecord = null;
             if(stateCode.equals(StateCode.AM.getStateCode())){
                 List<IncentiveActivityRecord> dbRecords =
                         incentiveRecordRepo.getRecordsByAsha(ashaId, startDate, endDate);
                 // AM Verified tab (101 / 105): ASHA Supervisor approval sets 105 on default activities
                 boolean isVerifiedTab = approvalStatusID.equals(101) || approvalStatusID.equals(105);
                 incentiveActivityRecord=   dbRecords
                         .stream()
                         .filter(r -> approvalStatusID == 0 ||
                                 approvalStatusID.equals(r.getApprovalStatus()) ||
                                 (isVerifiedTab && (Objects.equals(r.getApprovalStatus(), 101)
                                         || Objects.equals(r.getApprovalStatus(), 105))))
                         .collect(Collectors.toList());
                 if (isVerifiedTab) {
                     totalAmount = incentiveActivityRecord.stream()
                             .map(IncentiveActivityRecord::getAmount)
                             .filter(Objects::nonNull)
                             .mapToLong(Long::longValue)
                             .sum();
                 }
             }else if(stateCode.equals(StateCode.CG.getStateCode())){
                 List<IncentiveActivityRecord> dbRecords =
                         incentiveRecordRepo.getRecordsByAsha(ashaId, startDate, endDate);

                 if (Objects.equals(approvalStatusID, 104) && isOverDue) {
                       if("ASHA Supervisor".equalsIgnoreCase(roleName)){
                           incentiveActivityRecord = dbRecords.stream()

                                   // Overdue applicable statuses

                                   .filter(record ->
                                           (Objects.equals(record.getApprovalStatus(), 102)
                                                   || Objects.equals(record.getApprovalStatus(), 104)) && record.getIsDefaultActivity()
                                   )


                                   .peek(record -> {
                                       logger.info(
                                               "Overdue record matched: role={}, ashaId={}, " +
                                                       "recordId={}, oldStatus={}, default={}, " +
                                                       "approved={}, claimedDate={}",
                                               roleName,
                                               ashaId,
                                               record.getId(),
                                               record.getApprovalStatus(),
                                               record.getIsDefaultActivity(),
                                               record.getIsApproved(),
                                               record.getCalimedDate()
                                       );

                                       record.setApprovalStatus(104);
                                   })
                                   .collect(Collectors.toList());

                           overDue = incentiveActivityRecord.size();

                           totalAmount = incentiveActivityRecord.stream()
                                   .map(IncentiveActivityRecord::getAmount)
                                   .filter(Objects::nonNull)
                                   .mapToLong(Long::longValue)
                                   .sum();
                       }else  if("ANM".equalsIgnoreCase(roleName) || "CHO".equalsIgnoreCase(roleName)){
                           incentiveActivityRecord = dbRecords.stream()
                                   .filter(record -> {

                                       boolean isDefault =
                                               Boolean.TRUE.equals(record.getIsDefaultActivity());

                                       boolean isApproved =
                                               Boolean.TRUE.equals(record.getIsApproved());

                                       Integer status = record.getApprovalStatus();

                                       // 102:
                                       // Non-default OR approved default activity
                                       boolean status102 =
                                               Objects.equals(status, 102)
                                                       && (!isDefault || isApproved);

                                       // 105:
                                       // Only default activity
                                       boolean status105 =
                                               Objects.equals(status, 105)
                                                       && isDefault;

                                       // Already overdue
                                       boolean status104 =
                                               Objects.equals(status, 104);

                                       return status102 || status105 || status104;
                                   })
                                   .peek(record -> {
                                       logger.info(
                                               "Overdue record matched: role={}, ashaId={}, " +
                                                       "recordId={}, oldStatus={}, default={}, " +
                                                       "approved={}, claimedDate={}",
                                               roleName,
                                               ashaId,
                                               record.getId(),
                                               record.getApprovalStatus(),
                                               record.getIsDefaultActivity(),
                                               record.getIsApproved(),
                                               record.getCalimedDate()
                                       );

                                       record.setApprovalStatus(104);
                                   })
                                   .collect(Collectors.toList());

                           overDue = incentiveActivityRecord.size();

                           totalAmount = incentiveActivityRecord.stream()
                                   .map(IncentiveActivityRecord::getAmount)
                                   .filter(Objects::nonNull)
                                   .mapToLong(Long::longValue)
                                   .sum();

                       }


                     logger.info(
                             "Overdue final: role={}, ashaId={}, count={}, totalAmount={}",
                             roleName,
                             ashaId,
                             overDue,
                             totalAmount
                     );
                 } else  if("ASHA Supervisor".equalsIgnoreCase(roleName)){
                     if (approvalStatusID.equals(102)) {

                         incentiveActivityRecord = dbRecords.stream()
                                 .filter(record ->
                                         Objects.equals(record.getApprovalStatus(), 102)
                                 )
                                 .filter(record ->
                                         Boolean.TRUE.equals(
                                                 record.getIsDefaultActivity()
                                         )
                                 )
                                 .peek(record -> {
                                     logger.info(
                                             "Supervisor record matched: ashaId={}, " +
                                                     "recordId={}, oldStatus={}, isOverDue={}, " +
                                                     "defaultActivity={}",
                                             ashaId,
                                             record.getId(),
                                             record.getApprovalStatus(),
                                             isOverDue,
                                             record.getIsDefaultActivity()
                                     );

                                     if (isOverDue) {
                                         record.setApprovalStatus(104);
                                     }
                                 })
                                 .collect(Collectors.toList());

                         if (isOverDue) {
                             overDue = incentiveActivityRecord.size();
                         }

                         totalAmount = incentiveActivityRecord.stream()
                                 .map(IncentiveActivityRecord::getAmount)
                                 .filter(Objects::nonNull)
                                 .mapToLong(Long::longValue)
                                 .sum();

                     }else if (approvalStatusID.equals(103)) {

                         if (Objects.equals(approvalStatusID, 103)) {

                             // ASHA Supervisor can view only rejected default activities
                             // that are unclaimed
                             incentiveActivityRecord = dbRecords.stream()
                                     .filter(record ->
                                             Objects.equals(record.getApprovalStatus(), 103)
                                                     && Boolean.TRUE.equals(
                                                     record.getIsDefaultActivity()
                                             )
                                     )
                                     .collect(Collectors.toList());
                         }


                         totalAmount = incentiveActivityRecord.stream()
                                 .map(IncentiveActivityRecord::getAmount)
                                 .filter(Objects::nonNull)
                                 .mapToLong(Long::longValue)
                                 .sum();

                     } else if (approvalStatusID.equals(104) && isOverDue) {

                         /*
                          */
                         incentiveActivityRecord = dbRecords.stream()
                                 .filter(record ->
                                         Objects.equals(record.getApprovalStatus(), 102)
                                                 || Objects.equals(
                                                 record.getApprovalStatus(), 104
                                         )
                                                 || Objects.equals(
                                                 record.getApprovalStatus(), 105
                                         )
                                 )
                                 .filter(record ->
                                         Boolean.TRUE.equals(
                                                 record.getIsDefaultActivity()
                                         )
                                 )
                                 .peek(record ->
                                         record.setApprovalStatus(104)
                                 )
                                 .collect(Collectors.toList());

                         overDue = incentiveActivityRecord.size();

                         totalAmount = incentiveActivityRecord.stream()
                                 .map(IncentiveActivityRecord::getAmount)
                                 .filter(Objects::nonNull)
                                 .mapToLong(Long::longValue)
                                 .sum();

                     } else if (approvalStatusID.equals(101) || approvalStatusID.equals(105)) {

                         // Verified tab for ASHA Supervisor: 105 (Supervisor approved) + 101 (ANM verified)

                         incentiveActivityRecord = dbRecords.stream()
                                 .filter(record ->
                                         (
                                                 Objects.equals(
                                                         record.getApprovalStatus(), 101
                                                 )
                                                         || Objects.equals(
                                                         record.getApprovalStatus(), 105
                                                 )
                                         )
                                                 && Boolean.TRUE.equals(
                                                 record.getIsDefaultActivity()
                                         )
                                 )
                                 .collect(Collectors.toList());

                         totalAmount = incentiveActivityRecord.stream()
                                 .map(IncentiveActivityRecord::getAmount)
                                 .filter(Objects::nonNull)
                                 .mapToLong(Long::longValue)
                                 .sum();

                     } else if (approvalStatusID.equals(106)) {

                         incentiveActivityRecord = dbRecords.stream()
                                 .filter(record ->
                                         Objects.equals(record.getApprovalStatus(), 102)
                                                 && Boolean.TRUE.equals(
                                                 record.getIsDefaultActivity()
                                         )
                                                 && !Boolean.TRUE.equals(
                                                 record.getIsClaimed()
                                         )
                                 )
                                 .collect(Collectors.toList());

                         totalAmount = incentiveActivityRecord.stream()
                                 .map(IncentiveActivityRecord::getAmount)
                                 .filter(Objects::nonNull)
                                 .mapToLong(Long::longValue)
                                 .sum();

                     }else if (approvalStatusID.equals(0)) {

                         incentiveActivityRecord = dbRecords.stream()
                                 .filter(record ->
                                         (
                                                 Objects.equals(
                                                         record.getApprovalStatus(), 101
                                                 )
                                                         || Objects.equals(
                                                         record.getApprovalStatus(), 102
                                                 )
                                                         || Objects.equals(
                                                         record.getApprovalStatus(), 103
                                                 )
                                                         || Objects.equals(
                                                         record.getApprovalStatus(), 104
                                                 )
                                                         || Objects.equals(
                                                         record.getApprovalStatus(), 105
                                                 )
                                         )
                                                 && Boolean.TRUE.equals(
                                                 record.getIsDefaultActivity()
                                         )
                                 )
                                 .collect(Collectors.toList());

                     } else {

                         incentiveActivityRecord = Collections.emptyList();
                     }

                 }else if ("ANM".equalsIgnoreCase(roleName) || "CHO".equalsIgnoreCase(roleName)) {
                     if (approvalStatusID.equals(102)) {
                         if (Objects.equals(approvalStatusID, 102)) {

                             incentiveActivityRecord = dbRecords.stream()
                                     .peek(record -> {
                                         if (Objects.equals(record.getApprovalStatus(), 102)
                                                 && Boolean.TRUE.equals(record.getIsDefaultActivity())
                                                 && Boolean.TRUE.equals(record.getIsApproved())) {

                                             logger.info("Changing record status 102 to 105: id={}, activityId={}",
                                                     record.getId(), record.getActivityId());

                                             record.setApprovalStatus(105);
                                         }
                                     })
                                     .filter(record -> {
                                         boolean isDefault = Boolean.TRUE.equals(record.getIsDefaultActivity());
                                         boolean isClaimed = Boolean.TRUE.equals(record.getIsClaimed());
                                         Integer status = record.getApprovalStatus();
                                         boolean default105 = isDefault && Objects.equals(status, 105);


                                         boolean nonDefault102Claimed = !isDefault && Objects.equals(status, 102) && isClaimed;

                                         boolean other105 = !isDefault && Objects.equals(status, 105);

                                         return nonDefault102Claimed || default105 || other105;

                                     })
                                     .collect(Collectors.toList());
                             totalAmount = incentiveActivityRecord.stream()
                                     .map(IncentiveActivityRecord::getAmount)
                                     .filter(Objects::nonNull)
                                     .mapToLong(Long::longValue)
                                     .sum();

                             logger.info(
                                     "ANM final filtered records: count={}, totalAmount={}",
                                     incentiveActivityRecord.size(),
                                     totalAmount
                             );

                             incentiveActivityRecord.forEach(record ->
                                     logger.info(
                                             "Final record: id={}, activityId={}, status={}, " +
                                                     "default={}, approved={}",
                                             record.getId(),
                                             record.getActivityId(),
                                             record.getApprovalStatus(),
                                             record.getIsDefaultActivity(),
                                             record.getIsApproved()
                                     )
                             );
                         }
                         totalAmount = incentiveActivityRecord.stream()
                                 .map(IncentiveActivityRecord::getAmount)
                                 .filter(Objects::nonNull)
                                 .mapToLong(Long::longValue)
                                 .sum();

                         dbRecords.forEach(r ->
                                 logger.info(
                                         "DB Record -> id: {}, approvalStatus: {}, ashaId: {}, benId: {}, activityId: {}",
                                         r.getId(),
                                         r.getApprovalStatus(),
                                         r.getAshaId(),
                                         r.getBenId(),
                                         r.getActivityId()
                                 )
                         );
                     }else if (Objects.equals(approvalStatusID, 103)) {

                         // ANM/CHO can view all rejected activities
                         // that are unclaimed
                         incentiveActivityRecord = dbRecords.stream()
                                 .filter(record ->
                                         Objects.equals(record.getApprovalStatus(), 103)

                                 )
                                 .collect(Collectors.toList());
                         totalAmount = incentiveActivityRecord.stream()
                                 .map(IncentiveActivityRecord::getAmount)
                                 .filter(Objects::nonNull)
                                 .mapToLong(Long::longValue)
                                 .sum();
                     }else if(approvalStatusID.equals(106)){
                         incentiveActivityRecord = dbRecords.stream()
                                 .filter(r->!r.getIsClaimed() && r.getApprovalStatus().equals(102)).peek(r->{r.setApprovalStatus(106);}).collect(Collectors.toList());
                         totalAmount = incentiveActivityRecord.stream()
                                 .map(IncentiveActivityRecord::getAmount)
                                 .filter(Objects::nonNull)
                                 .mapToLong(Long::longValue)
                                 .sum();
                     }else if(approvalStatusID.equals(101) || approvalStatusID.equals(105)){
                         // ANM/CHO Verified tab: only records the ANM verified (101).
                         // 105 = ASHA Supervisor approved, still pending for ANM.
                         incentiveActivityRecord = dbRecords.stream()
                                 .filter(r -> Objects.equals(r.getApprovalStatus(), 101))
                                 .collect(Collectors.toList());
                         totalAmount = incentiveActivityRecord.stream()
                                 .map(IncentiveActivityRecord::getAmount)
                                 .filter(Objects::nonNull)
                                 .mapToLong(Long::longValue)
                                 .sum();
                     }else if(approvalStatusID.equals(0)){
                         incentiveActivityRecord = dbRecords.stream()
                                 .filter(r->((r.getApprovalStatus().equals(102) && r.getIsClaimed()) ||(r.getApprovalStatus().equals(102) && !r.getIsClaimed()) || r.getApprovalStatus().equals(103) || r.getApprovalStatus().equals(105) || r.getApprovalStatus().equals(101) || r.getApprovalStatus().equals(104))).collect(Collectors.toList());
                     } else{
                         incentiveActivityRecord = dbRecords.stream()
                             .filter(r -> {

                                 if (approvalStatusID != 0
                                         && !approvalStatusID.equals(r.getApprovalStatus())) {
                                     return false;
                                 }

                                 // 102 should be visible only after 24 hours
                                 if (r.getApprovalStatus().equals(102)) {
                                     return true;
                                 }

                                 // 105 should always be visible
                                 return true;
                             })
                             .peek(r -> {
                                 if (r.getApprovalStatus().equals(102)) {
                                     r.setApprovalStatus(105);
                                 }
                             })
                             .collect(Collectors.toList());
                     }

                 }


                 logger.info("CG - Records after approvalStatus filter: {}", incentiveActivityRecord.size());

             }
            logger.info("Final incentiveActivityRecord count: {}", incentiveActivityRecord.size());
            logger.info("Final incentiveActivityRecord: {}",
                    new Gson().toJson(incentiveActivityRecord));

            List<Map<String, Object>> activityList = new ArrayList<>();
            for (IncentiveActivityRecord record : incentiveActivityRecord) {
                Map<String, Object> activity = new HashMap<>();
                activity.put("reason", record.getReason());
                activity.put("otherReason", record.getOtherReason());
                activity.put("approvalDate", record.getApprovalDate());

                // CG ANM/CHO: ASHA Supervisor approved (105) is still pending for ANM, so show it as 102
                Integer displayStatus = record.getApprovalStatus();
                if (stateCode.equals(StateCode.CG.getStateCode())
                        && ("ANM".equalsIgnoreCase(roleName) || "CHO".equalsIgnoreCase(roleName))
                        && Objects.equals(displayStatus, IncentiveApprovalStatus.APPROVED.getCode())) {
                    displayStatus = IncentiveApprovalStatus.PENDING.getCode();
                }
                activity.put("approvalStatus", displayStatus);
                if(record.getVerifiedByUserId()!=null){
                    activity.put("verifiedByUserName", userService.getUserDetail(record.getVerifiedByUserId()).getName());
                    activity.put("verifiedByUserId", record.getVerifiedByUserId());
                    UserServiceRoleDTO roles = userService.getUserDetail(record.getVerifiedByUserId());
                    activity.put("role", (roles != null ) ? roles.getRoleName() : null);


                }
                activity.put("isClaimed", record.getIsClaimed());
                activity.put("claimedDate", record.getCalimedDate());



                activityList.add(activity);
            }

            asha.put("facilityId", facilityID);
            asha.put("facilityName", facilityName);
            asha.put("facilityType", facilityType);
            asha.put("userId", row[0]);
            asha.put("fullName", fullName(row[1], row[2]));
            asha.put("employeeId", row[0]);
            asha.put("mobile", str(row[4]).isEmpty() ? null : str(row[4]));
            asha.put("gender", str(row[5]).isEmpty() ? null : str(row[5]));
            asha.put("totalAmount", totalAmount);
            asha.put("activities", activityList);





            if (countList != null && !countList.isEmpty()) {
                Object[] counts = countList.get(0);
                logger.info("Count List = {}", Arrays.deepToString(countList.toArray()));
                logger.info("101={}, 102={}, 103={}, 101+105={}",
                        counts[0], counts[1], counts[2], counts[3]);

                if(stateCode.equals(StateCode.CG.getStateCode())){
                    if(roleName.equalsIgnoreCase("ANM")){
                        verified = counts[0] != null ? ((Number) counts[0]).longValue() : 0;
                        rejected = counts[2] != null ? ((Number) counts[2]).longValue() : 0;
                        if(approvalStatusID.equals(106)){
                            unclaimedCount = counts[1] != null ? ((Number) counts[1]).longValue() : 0;

                        }else if(approvalStatusID.equals(0)){
                            unclaimedCount = counts[1] != null ? ((Number) counts[1]).longValue() : 0;
                            pending = counts[3] != null ? ((Number) counts[3]).longValue() : 0;

                        }else{

                            pending = counts[3] != null ? ((Number) counts[3]).longValue() : 0;

                        }


                    }else if(roleName.equalsIgnoreCase("ASHA Supervisor")) {
                        // Verified = 101 (ANM verified) + 105 (Supervisor approved), same as dashboard tile
                        verified = counts[3] != null ? ((Number) counts[3]).longValue() : 0;

                        if(approvalStatusID.equals(106)){
                            unclaimedCount = counts[1] != null ? ((Number) counts[1]).longValue() : 0;

                        }else if(approvalStatusID.equals(0)){
                            unclaimedCount = counts[1] != null ? ((Number) counts[1]).longValue() : 0;
                            pending = counts[1] != null ? ((Number) counts[1]).longValue() : 0;

                        }else{
                            pending = counts[1] != null ? ((Number) counts[1]).longValue() : 0;

                        }
                        rejected = counts[2] != null ? ((Number) counts[2]).longValue() : 0;


                    }
                }else {
                    // AM: Verified = 101 + 105
                    verified = (counts[0] != null ? ((Number) counts[0]).longValue() : 0)
                            + (counts.length > 3 && counts[3] != null ? ((Number) counts[3]).longValue() : 0);
                    pending = counts[1] != null ? ((Number) counts[1]).longValue() : 0;
                    rejected = counts[2] != null ? ((Number) counts[2]).longValue() : 0;
                }

            }



            if (verified > 0) overallVerified++;
            if (rejected > 0) overallRejected++;
            if (pending > 0) {
                if (isOverDue) overallOverDue++; else overallPending++;
            }
            if (unclaimedCount > 0) overallUnclaimed++;

            if (unclaimedCount > 0) overallUnclaimed += 1;

            asha.put("pending", pending);
            asha.put("verified", verified);
            asha.put("rejected", rejected);
            asha.put("unClaimed", unclaimedCount);

            int approvalStatus = 0;

            if (!activityList.isEmpty()) {
                approvalStatus = (int) activityList.get(0).get("approvalStatus");
            }
            if ((!approvalStatusID.equals(106) || !facilityId.equals(0))) {

                if (totalAmount == null || totalAmount <= 0) {
                    logger.info(
                            "Skipping ASHA {} because totalAmount={}",
                            ashaId,
                            totalAmount
                    );
                    continue;
                }
            }

            logger.info(
                    "Incentive counts for ASHA ID {} - pending: {}, verified: {}, rejected: {}, unclaimedCount: {}, overallOverDue: {} , approvalStatus: {}",
                    ashaId,
                    pending,
                    verified,
                    rejected,
                    unclaimedCount,
                    overallOverDue,approvalStatus
            );

            if (pending == 0 && verified == 0 && rejected == 0 && unclaimedCount == 0 && overDue==0) continue;

            if (approvalStatusID.equals(0)) {
                asha.put("approvalStatus", approvalStatus);

            } else {
                asha.put("approvalStatus", approvalStatusID);

            }

            ashaList.add(asha);
        }

        Map<String, Object> response = new HashMap<>();

        Map<String, Object> approvalStatus = new HashMap<>();
        approvalStatus.put("verified", overallVerified);
        approvalStatus.put("pending", overallPending);
        approvalStatus.put("rejected", overallRejected);
        approvalStatus.put("unClaimed", overallUnclaimed);
        approvalStatus.put("overDue", overallOverDue);

        response.put("approvalStatus", approvalStatus);
        response.put("data", ashaList);
        response.put("statusCode", 200);

        return response;
    }

    private boolean isAfter24Hours(Timestamp claimedDate) {
        if (claimedDate == null) {
            return false;
        }

        long now = System.currentTimeMillis();
        long diff = now - claimedDate.getTime();

        logger.info("Now: {}", new Timestamp(now));
        logger.info("ClaimedDate: {}", claimedDate);
        logger.info("Diff(ms): {}", diff);
        logger.info("Diff(hours): {}", diff / (1000 * 60 * 60.0));

        return diff >= 24L * 60 * 60 * 1000;
    }
    private boolean isWithin24Hours(Timestamp claimedDate) {
        if (claimedDate == null) {
            return false;
        }

        long diff = System.currentTimeMillis() - claimedDate.getTime();
        return diff <= 24 * 60 * 60 * 1000L;
    }


    private String getGroupNameByState(Integer stateCode) {
        switch (stateCode) {
            case 5:
                return "! ACTIVITY";
            default:
                return "ACTIVITY";
        }
    }

    @Transactional
    public int updateApprovalStatus(Integer ashaId,
                                    Integer month,
                                    Integer year,
                                    Integer approvalStatus,
                                    String incentiveIds,
                                    String reason,
                                    String otherReason,
                                    String token) {
        try {
            String title = null;
            String body = null;
            Timestamp approvalDate = Timestamp.valueOf(LocalDateTime.now());

            LocalDate startLocalDate = LocalDate.of(year, month, 1);
            LocalDate endLocalDate = startLocalDate.plusMonths(1);

            Timestamp startDate = Timestamp.valueOf(startLocalDate.atStartOfDay());
            Timestamp endDate = Timestamp.valueOf(endLocalDate.atStartOfDay());

            Integer ashaSupervisorUserId = jwtUtil.extractUserId(token);
            logger.info("Asha Supervisor User Id : {}", ashaSupervisorUserId);
            logger.info("Asha Incentive   Id : {}", incentiveIds);
            UserServiceRoleDTO ashaSupervisorDetails = userService.getUserDetail(ashaSupervisorUserId);

            int updatedCount = 0;
             if(incentiveIds.isEmpty()){
                 if (approvalStatus.equals(IncentiveApprovalStatus.REJECTED.getCode())) {
                     updatedCount = incentiveRecordRepo.updateApprovalStatusById(
                             approvalStatus,
                             ashaId,
                             ashaSupervisorUserId,
                             ashaSupervisorDetails.getUserName(),
                             reason,
                             approvalDate,
                             otherReason
                     );
                 } else {

                     if (ashaSupervisorDetails.getStateId().equals(StateCode.AM.getStateCode())) {

                         if ("ASHA Supervisor".equalsIgnoreCase(ashaSupervisorDetails.getRoleName())) {
                             // AM: ASHA Supervisor approval -> default activities 105, other activities as requested
                             updatedCount = incentiveRecordRepo.updateApprovalStatusByAshaAndDateRangeAndDefaultFlag(
                                     ashaId, IncentiveApprovalStatus.APPROVED.getCode(), true, startDate, endDate,
                                     approvalDate, ashaSupervisorUserId, ashaSupervisorDetails.getUserName());
                             updatedCount += incentiveRecordRepo.updateApprovalStatusByAshaAndDateRangeAndDefaultFlag(
                                     ashaId, approvalStatus, false, startDate, endDate,
                                     approvalDate, ashaSupervisorUserId, ashaSupervisorDetails.getUserName());
                         } else {
                             updatedCount = incentiveRecordRepo.updateApprovalStatusByAshaAndDateRange(
                                     ashaId, approvalStatus, startDate, endDate,
                                     approvalDate, ashaSupervisorUserId,
                                     ashaSupervisorDetails.getUserName());
                         }

                     } else if(ashaSupervisorDetails.getStateId().equals(StateCode.CG.getStateCode())){

                         if ("ASHA Supervisor".equalsIgnoreCase(ashaSupervisorDetails.getRoleName())) {

                             updatedCount = incentiveRecordRepo.updateApprovalStatusByAshaAndDateRange(
                                     ashaId, 105, startDate, endDate,
                                     approvalDate, ashaSupervisorUserId,
                                     ashaSupervisorDetails.getUserName());

                         } else if("ANM".equalsIgnoreCase(ashaSupervisorDetails.getRoleName())){

                             updatedCount = incentiveRecordRepo.updateApprovalStatusByAshaAndDateRangeForDefaultActivity(
                                     ashaId, approvalStatus, startDate, endDate,
                                     approvalDate, ashaSupervisorUserId,
                                     ashaSupervisorDetails.getUserName());

                         }
                     }
                 }
             }else {
                 if (approvalStatus.equals(IncentiveApprovalStatus.REJECTED.getCode())) {
                     if (incentiveIds != null && !incentiveIds.trim().isEmpty()) {
                         List<Long> ids = Arrays.stream(incentiveIds.split(","))
                                 .map(String::trim)
                                 .filter(value -> !value.isEmpty())
                                 .map(Long::valueOf)
                                 .collect(Collectors.toList());

                         updatedCount += incentiveRecordRepo.updateApprovalStatusByIdsAndIncentiveIds(
                                 approvalStatus,
                                 ashaId,
                                 ashaSupervisorUserId,
                                 ashaSupervisorDetails.getUserName(),
                                 reason,
                                 approvalDate,
                                 otherReason,
                                 ids
                         );
                     }
                 } else {

                     if (ashaSupervisorDetails.getStateId().equals(StateCode.AM.getStateCode())) {
                         if (incentiveIds != null && !incentiveIds.trim().isEmpty()) {

                             for (String incentiveId : incentiveIds.split(",")) {

                                 Long id = Long.parseLong(incentiveId.trim());

                                 Integer statusToSet = approvalStatus;
                                 if ("ASHA Supervisor".equalsIgnoreCase(ashaSupervisorDetails.getRoleName())) {
                                     // AM: ASHA Supervisor approval -> default activities 105
                                     boolean isDefault = incentiveRecordRepo.findById(id)
                                             .map(r -> Boolean.TRUE.equals(r.getIsDefaultActivity()))
                                             .orElse(false);
                                     if (isDefault) {
                                         statusToSet = IncentiveApprovalStatus.APPROVED.getCode();
                                     }
                                 }

                                 updatedCount = incentiveRecordRepo.updateApprovalStatusByIncentiveId(id, ashaId, statusToSet, approvalDate, ashaSupervisorUserId, ashaSupervisorDetails.getUserName());

                             }
                         }


                     } else if(ashaSupervisorDetails.getStateId().equals(StateCode.CG.getStateCode())){

                         if ("ASHA Supervisor".equalsIgnoreCase(ashaSupervisorDetails.getRoleName())) {

                             if (incentiveIds != null && !incentiveIds.trim().isEmpty()) {

                                 List<Long> ids = Arrays.stream(incentiveIds.split(","))
                                         .map(String::trim)
                                         .filter(value -> !value.isEmpty())
                                         .map(Long::valueOf)
                                         .collect(Collectors.toList());

                                 updatedCount = incentiveRecordRepo.updateApprovalStatusByIncentiveIds(ids, ashaId, 105, approvalDate, ashaSupervisorUserId, ashaSupervisorDetails.getUserName());

                             }


                         } else if("ANM".equalsIgnoreCase(ashaSupervisorDetails.getRoleName())){

                             if (incentiveIds != null && !incentiveIds.trim().isEmpty()) {
                                 List<Long> ids = Arrays.stream(incentiveIds.split(","))
                                         .map(String::trim)
                                         .filter(value -> !value.isEmpty())
                                         .map(Long::valueOf)
                                         .collect(Collectors.toList());

                                 updatedCount = incentiveRecordRepo.updateApprovalStatusByIncentiveIds(ids,
                                         ashaId, approvalStatus,
                                         approvalDate, ashaSupervisorUserId,
                                         ashaSupervisorDetails.getUserName());
                             }

                         }
                     }
                 }
             }


            if (updatedCount > 0) {
                sendApprovalNotification(
                        approvalStatus,
                        ashaId,
                        month,
                        year,
                        reason,
                        otherReason,
                        ashaSupervisorUserId,
                        ashaSupervisorDetails
                );

                boolean isApproved = !approvalStatus.equals(IncentiveApprovalStatus.REJECTED.getCode());

                // Final approval: AM mein supervisor/CHO, CG mein sirf ANM
                // (CG mein ASHA Supervisor ka status 105 intermediate hai, uspar payment nahi)
                boolean isFinalApprover =
                        ashaSupervisorDetails.getStateId().equals(StateCode.AM.getStateCode())
                                || (ashaSupervisorDetails.getStateId().equals(StateCode.CG.getStateCode())
                                && "ANM".equalsIgnoreCase(ashaSupervisorDetails.getRoleName()));

                if (isApproved && isFinalApprover) {
                    List<IncentiveActivityRecord> approvedRecords;

                    if (incentiveIds == null || incentiveIds.trim().isEmpty()) {
                        if (ashaSupervisorDetails.getStateId().equals(StateCode.AM.getStateCode())
                                && "ASHA Supervisor".equalsIgnoreCase(ashaSupervisorDetails.getRoleName())) {
                            // AM: default activities were set to 105 by the supervisor approval
                            approvedRecords = incentiveRecordRepo.findApprovedByStatusesAndDateRange(
                                    ashaId,
                                    Arrays.asList(approvalStatus, IncentiveApprovalStatus.APPROVED.getCode()),
                                    startDate, endDate);
                        } else {
                            approvedRecords = incentiveRecordRepo
                                    .findApprovedForMonth(
                                            ashaId, approvalStatus);
                        }
                    } else {
                        List<Long> ids = Arrays.stream(incentiveIds.split(","))
                                .map(String::trim).filter(v -> !v.isEmpty())
                                .map(Long::valueOf).collect(Collectors.toList());
                        approvedRecords = incentiveRecordRepo.findAllById(ids);
                    }

                    triggerPayment(ashaId, month, year, approvedRecords,
                            ashaSupervisorDetails, ashaSupervisorUserId);
                }
            }

            return updatedCount;

        } catch (Exception e) {
            logger.error("Update claim :" + e.getMessage());
            e.printStackTrace();
            return 0;
        }
    }


    private void sendApprovalNotification(
            Integer approvalStatus,
            Integer ashaId,
            Integer month,
            Integer year,
            String reason,
            String otherReason,
            Integer supervisorId,
            UserServiceRoleDTO supervisor) {

        String title;
        String body;

        if (approvalStatus.equals(IncentiveApprovalStatus.REJECTED.getCode())) {

            title = "Incentive Rejected";

            body = "Incentive claim for " + Month.of(month).name() + " " + year + " has been rejected.";

            notificationService.sendNotification(
                    "FLW", "NA",
                    title,
                    body,
                    "INCENTIVE_REJECTED",
                    "INCENTIVE",
                    supervisorId);

            body = supervisor.getName() + " has rejected your incentive claim for "
                    + Month.of(month).name() + " " + year + "due to "+reason+" "+otherReason;

            notificationService.sendNotification(
                    "FLW", "NA",
                    title,
                    body,
                    "INCENTIVE_REJECTED",
                    "INCENTIVE",
                    ashaId);

        } else {

            title = "Incentive Approved";

            body = "Incentive claim for " + Month.of(month).name() + " " + year + " has been approved.";

            notificationService.sendNotification(
                    "FLW", "NA",
                    title,
                    body,
                    "INCENTIVE_CLAIMED",
                    "INCENTIVE",
                    supervisorId);

            body = supervisor.getName() + " has approved your incentive claim for "
                    + Month.of(month).name() + " " + year;

            notificationService.sendNotification(
                    "FLW", "NA",
                    title,
                    body,
                    "INCENTIVE_CLAIMED",
                    "INCENTIVE",
                    ashaId);
        }
    }

    public void triggerPayment(Integer ashaId, Integer month, Integer year,
                               List<IncentiveActivityRecord> approvedRecords,
                               UserServiceRoleDTO supervisor, Integer supervisorUserId) {

        logger.info("========================================");
        logger.info("SSD Request Send to portal");
        logger.info("========================================");

        try {
            if (approvedRecords == null || approvedRecords.isEmpty()) {
                logger.info("No approved records, payment not triggered for asha {}", ashaId);
                return;
            }

            LocalDate first = LocalDate.of(year, month, 1);

            Period period = new Period();
            period.setStart(first.toString());
            period.setEnd(first.withDayOfMonth(first.lengthOfMonth()).toString());

            VerifiedBy verifiedBy = new VerifiedBy();
            verifiedBy.setEmployeeId("NRHM-22547");
            verifiedBy.setName(supervisor.getUserName());

            Map<Long, List<IncentiveActivityRecord>> byActivity =
                    approvedRecords.stream()
                            .collect(Collectors.groupingBy(
                                    IncentiveActivityRecord::getActivityId
                            ));

            List<PaymentItem> items = new ArrayList<>();

            byActivity.forEach((activityId, recs) -> {

                var activityOpt = incentivesRepo.findById(activityId);

                // Activity not found -> skip
                if (activityOpt.isEmpty()) {
                    logger.warn(
                            "Activity not found, skipping payment item. activityId={}",
                            activityId
                    );
                    return;
                }

                var activity = activityOpt.get();

                // State Activity Code null -> skip
                if (activity.getStateActivityCode() == null) {
                    logger.warn(
                            "State Activity Code is null, skipping payment item. activityId={}",
                            activityId
                    );
                    return;
                }

                long count = recs.size();

                long total = recs.stream()
                        .mapToLong(r -> r.getAmount() == null ? 0L : r.getAmount())
                        .sum();

                PaymentItem item = new PaymentItem();

                item.setActivityCode(
                        String.valueOf(activity.getStateActivityCode())
                );

                item.setCount(String.valueOf(count));
                item.setIncentiveAmount(String.valueOf(total));

                items.add(item);
            });

            // Agar saare records ka activity code null tha
            if (items.isEmpty()) {
                logger.info(
                        "No valid payment items found for asha {}, payment not triggered",
                        ashaId
                );
                return;
            }

            String timestamp = OffsetDateTime.now(ZoneId.of("Asia/Kolkata"))
                    .truncatedTo(ChronoUnit.SECONDS)
                    .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);

            if (employeeMasterRepo.findUserByUserID(ashaId) != null) {

                String empId = employeeMasterRepo
                        .findUserByUserID(ashaId)
                        .getEmployeeID();

                if (empId != null) {

                    PaymentRequest paymentRequest = new PaymentRequest(
                            UUID.randomUUID().toString(),
                            "AMRIT",
                            period,
                            String.valueOf(30638),
                            timestamp,
                            verifiedBy,
                            items
                    );

                    logger.info(
                            "PAYMENT REQUEST Payload: {}",
                            new Gson().toJson(paymentRequest)
                    );

                    paymentService.sendPaymentRequest(paymentRequest);
                }
            }

        } catch (Exception e) {
            logger.error(
                    "Payment request failed for asha {}: {}",
                    ashaId,
                    e.getMessage(),
                    e
            );
        }
    }
    private JSONObject buildEmptyIncentiveSummary() {
        JSONObject summary = new JSONObject();
        summary.put("verified", 0);
        summary.put("rejected", 0);
        summary.put("pending", 0);
        summary.put("totalAmount", 0);
        return summary;
    }

    private String str(Object val) {
        return val != null ? val.toString() : "";
    }

    private String fullName(Object first, Object last) {
        return (str(first) + " " + str(last)).trim();
    }
}