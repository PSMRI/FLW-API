package com.iemr.flw.service.impl;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Date;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.iemr.flw.domain.iemr.EyeCheckupVisit;
import com.iemr.flw.domain.iemr.IncentiveActivity;
import com.iemr.flw.dto.iemr.EyeCheckupListDTO;
import com.iemr.flw.dto.iemr.EyeCheckupRequestDTO;
import com.iemr.flw.masterEnum.GroupName;
import com.iemr.flw.domain.iemr.BenFlowStatus;
import com.iemr.flw.repo.iemr.*;
import com.iemr.flw.service.IncentiveLogicService;
import com.iemr.flw.service.UserService;
import com.iemr.flw.utils.JwtUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.PropertySource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import com.iemr.flw.domain.identity.BenHealthIDDetails;
import com.iemr.flw.domain.identity.RMNCHBeneficiaryDetailsRmnch;
import com.iemr.flw.domain.identity.RMNCHBornBirthDetails;
import com.iemr.flw.domain.identity.RMNCHHouseHoldDetails;
import com.iemr.flw.domain.identity.RMNCHMBeneficiaryAccount;
import com.iemr.flw.domain.identity.RMNCHMBeneficiaryImage;
import com.iemr.flw.domain.identity.RMNCHMBeneficiaryaddress;
import com.iemr.flw.domain.identity.RMNCHMBeneficiarycontact;
import com.iemr.flw.domain.identity.RMNCHMBeneficiarydetail;
import com.iemr.flw.domain.identity.RMNCHMBeneficiarymapping;
import com.iemr.flw.dto.identity.GetBenRequestHandler;
import com.iemr.flw.mapper.InputMapper;
import com.iemr.flw.domain.iemr.BenAnthropometryDetail;
import com.iemr.flw.domain.iemr.BenPhysicalVitalDetail;
import com.iemr.flw.repo.identity.BeneficiaryRepo;
import com.iemr.flw.repo.identity.HouseHoldRepo;
import com.iemr.flw.repo.identity.HouseholdMigrationLogRepo;
import com.iemr.flw.repo.iemr.BenAnthropometryRepo;
import com.iemr.flw.repo.iemr.BenPhysicalVitalRepo;
import com.iemr.flw.service.BeneficiaryService;
import com.iemr.flw.utils.config.ConfigProperties;
import com.iemr.flw.utils.http.HttpUtils;
import org.springframework.transaction.annotation.Transactional;

@Service
@Qualifier("rmnchServiceImpl")

public class BeneficiaryServiceImpl implements BeneficiaryService {

    private final Logger logger = LoggerFactory.getLogger(BeneficiaryServiceImpl.class);
    @Value("${door-to-door-page-size}")
    private String door_to_door_page_size;

    @Value("${fhir-url}")
    private String fhirUrl;

    @Value("${getHealthID}")
    private String getHealthID;
    @Autowired
    private BeneficiaryRepo beneficiaryRepo;

    @Autowired
    private HouseholdMigrationLogRepo householdMigrationLogRepo;

    @Autowired
    private HouseHoldRepo houseHoldRepo;
    @Autowired
    private GeneralOpdRepo generalOpdRepo;

    @Autowired
    IncentivesRepo incentivesRepo;

    @Autowired
    IncentiveRecordRepo recordRepo;

    @Autowired
    private EyeCheckUpVisitRepo eyeCheckUpVisitRepo;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private UserService userService;

    @Autowired
    private IncentiveLogicService incentiveLogicService;

    @Autowired
    private BenFlowStatusRepo benFlowStatusRepo;

    @Autowired
    private UserServiceRoleRepo userRepo;

    @Autowired
    private BenAnthropometryRepo benAnthropometryRepo;

    @Autowired
    private BenPhysicalVitalRepo benPhysicalVitalRepo;

    @Autowired
    private WorklistPagePrefetch worklistPagePrefetch;

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("dd-MM-yyyy");


    @Override
    public String getBenData(GetBenRequestHandler request, String authorisation) throws Exception {

        if (request == null) {
            throw new Exception("Invalid request");
        }

        if (request.getPageNo() == null || request.getPageNo() < 0) {
            throw new Exception("Invalid page number");
        }

        int pageSize = Integer.parseInt(door_to_door_page_size);

        // Stop TB path: filter by providerServiceMapID + villageID
        // Paginated at the DB level (LIMIT/OFFSET) instead of loading every flow row for
        // the whole village into memory and slicing in Java — cost is O(pageSize), not
        // O(village size), on every page including page 0. See BeneficiaryRepo for the
        // underlying query.
        if (request.getProviderServiceMapID() != null && request.getVillageID() != null) {
            long tStart = System.currentTimeMillis();
            long totalCount = beneficiaryRepo.countVillageWorklist(
                    request.getProviderServiceMapID(), request.getVillageID());
            long tCount = System.currentTimeMillis();

            if (totalCount == 0) return null;

            int totalPage = (int) Math.ceil((double) totalCount / pageSize);
            int offset = request.getPageNo() * pageSize;
            if (offset >= totalCount) return null;

            List<BigInteger> addressIds = beneficiaryRepo.getVillageWorklistAddressIds(
                    request.getProviderServiceMapID(), request.getVillageID(), pageSize, offset);
            long tIds = System.currentTimeMillis();

            if (addressIds.isEmpty()) return null;

            // Was findAddressesByIds() - a single "IN :ids" JPQL query. Hit a reproducible
            // Hibernate 6.4.1 bug there: "Binding is multi-valued; illegal call to
            // #getBindValue" even with a well-formed, non-empty id list (confirmed live
            // against 192.168.45.40 - the 10 rows returned have no NULLs/type issues, so
            // this isn't a data problem). WorklistPagePrefetch reads them in one native query
            // with the ids as numeric literals (no collection binding), keeping page order;
            // the per-id loop stays as the fallback.
            List<RMNCHMBeneficiaryaddress> pageAddresses;
            try {
                pageAddresses = worklistPagePrefetch.addressesInOrder(addressIds);
            } catch (Exception e) {
                logger.warn("Worklist address batch failed, reading one by one: " + e.getMessage());
                pageAddresses = addressIds.stream()
                        .map(beneficiaryRepo::getAddressById)
                        .filter(java.util.Objects::nonNull)
                        .collect(Collectors.toList());
            }

            if (pageAddresses.isEmpty()) return null;
            long tAddr = System.currentTimeMillis();

            String timingLabel = "[WORKLIST-TIMING] psm=" + request.getProviderServiceMapID()
                    + " village=" + request.getVillageID() + " page=" + request.getPageNo() + "/" + totalPage
                    + " pageSize=" + pageSize + " villageTotal=" + totalCount
                    + " | countMs=" + (tCount - tStart) + " idsMs=" + (tIds - tCount) + " addressMs=" + (tAddr - tIds);
            return getMappingsForAddressIDs(pageAddresses, totalPage, authorisation, timingLabel, tStart);
        }

        // Normal FLW/ASHA path
        if (request.getAshaId() == null) {
            throw new Exception("Invalid/missing asha details");
        }

        String userName = beneficiaryRepo.getUserName(request.getAshaId());

        if (userName == null || userName.isEmpty()) {
            throw new Exception("Asha details not found, please contact administrator");
        }

        request.setUserName(userName);

        PageRequest pageRequest = PageRequest.of(request.getPageNo(), pageSize);

        Page<RMNCHMBeneficiaryaddress> pageResult;

        if (request.getFromDate() != null && request.getToDate() != null) {

            if (request.getFromDate().after(request.getToDate())) {
                throw new Exception("Invalid date range");
            }

            pageResult = beneficiaryRepo.getBenDataWithinDates(
                    userName,
                    request.getFromDate(),
                    request.getToDate(),
                    pageRequest
            );

        } else {
            pageResult = beneficiaryRepo.getBenDataByUser(userName, pageRequest);
        }

        if (!pageResult.hasContent()) {
            return null;
        }

        return getMappingsForAddressIDs(
                pageResult.getContent(),
                pageResult.getTotalPages(),
                authorisation,
                null,
                0L
        );
    }


    // timingLabel != null logs one [WORKLIST-TIMING] line per page (Stop TB village path) so camp-laptop
    // logs show where each page's time goes.
    /**
     * FLW-1250: households registered by the ASHA, with or without members, so a Migrant household at
     * 0/4 (or any household whose members are not registered yet) comes back after a reinstall or on a
     * new device. getBeneficiaryData returns a household only through one of its members. Same paging
     * and ashaId / fromDate / toDate rules as getBeneficiaryData (dates on the household's LastModDate).
     * Each item is the household record plus registeredMembers.
     */
    @Override
    public String getHouseholdData(GetBenRequestHandler request) throws Exception {
        if (request == null) {
            throw new Exception("Invalid request");
        }
        if (request.getPageNo() == null || request.getPageNo() < 0) {
            throw new Exception("Invalid page number");
        }
        if (request.getAshaId() == null) {
            throw new Exception("Invalid/missing asha details");
        }
        String userName = beneficiaryRepo.getUserName(request.getAshaId());
        if (userName == null || userName.isEmpty()) {
            throw new Exception("Asha details not found, please contact administrator");
        }
        int pageSize = Integer.parseInt(door_to_door_page_size);
        PageRequest pageRequest = PageRequest.of(request.getPageNo(), pageSize);
        Page<RMNCHHouseHoldDetails> page;
        if (request.getFromDate() != null && request.getToDate() != null) {
            if (request.getFromDate().after(request.getToDate())) {
                throw new Exception("Invalid date range");
            }
            page = houseHoldRepo.getHouseholdsByUserWithinDates(userName, request.getFromDate(),
                    request.getToDate(), pageRequest);
        } else {
            page = houseHoldRepo.getHouseholdsByUser(userName, pageRequest);
        }
        if (!page.hasContent()) {
            return null;
        }
        Gson gson = new GsonBuilder().setDateFormat("MMM dd, yyyy h:mm:ss a").create();
        List<Map<String, Object>> data = new ArrayList<>();
        for (RMNCHHouseHoldDetails household : page.getContent()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("houseoldId", household.getHouseoldId());
            item.put("registeredMembers", household.getHouseoldId() == null ? 0
                    : houseHoldRepo.countRegisteredMembers(household.getHouseoldId()));
            item.put("householdDetails", household);
            data.add(item);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("data", data);
        response.put("pageSize", pageSize);
        response.put("totalPage", page.getTotalPages());
        return gson.toJson(response);
    }

    @Override
    public String getHouseholdMigrationLog(Long houseoldId) throws Exception {
        if (houseoldId == null) {
            throw new Exception("houseoldId is required");
        }
        Gson gson = new GsonBuilder().setDateFormat("MMM dd, yyyy h:mm:ss a").create();
        return gson.toJson(householdMigrationLogRepo.getByHouseholdId(houseoldId));
    }

    private String getMappingsForAddressIDs(List<RMNCHMBeneficiaryaddress> addressList, int totalPage,
                                            String authorisation, String timingLabel, long tStart) {
        long tBuildStart = System.currentTimeMillis();
        List<Map<String, Object>> resultList = buildBeneficiaryRecords(addressList, authorisation);
        long tBuild = System.currentTimeMillis();

        Map<String, Object> response = new HashMap<>();
        response.put("data", resultList);
        response.put("pageSize", Integer.parseInt(door_to_door_page_size));
        response.put("totalPage", totalPage);
        Gson gson = new GsonBuilder().setDateFormat("MMM dd, yyyy h:mm:ss a").create();
        String json = gson.toJson(response);

        if (timingLabel != null) {
            long tEnd = System.currentTimeMillis();
            logger.info(timingLabel + " buildMs=" + (tBuild - tBuildStart) + " jsonMs=" + (tEnd - tBuild)
                    + " totalMs=" + (tEnd - tStart) + " rows=" + resultList.size() + "/" + addressList.size()
                    + " bytes=" + json.length());
        }
        return json;
    }

    // One record per beneficiary, in the same JSON shape getBeneficiaryData returns, keyed by BenRegId.
    // Used by the STOP-TB changes feed; a BenRegId with no mapping or address is left out.
    @Override
    public Map<Long, String> getBeneficiaryRecordsByRegIds(List<Long> benRegIds, String authorisation) {
        // Two queries for the whole page; the per-beneficiary lookups stay as the fallback.
        Map<Long, RMNCHMBeneficiaryaddress> addressByRegId;
        try {
            addressByRegId = worklistPagePrefetch.addressesForRegIds(benRegIds);
        } catch (Exception e) {
            logger.warn("Beneficiary address prefetch failed, using per-beneficiary queries: " + e.getMessage());
            addressByRegId = new LinkedHashMap<>();
            for (Long benRegId : benRegIds) {
                RMNCHMBeneficiarymapping m = beneficiaryRepo.getById(BigInteger.valueOf(benRegId));
                if (m == null || m.getBenAddressId() == null) continue;
                RMNCHMBeneficiaryaddress a = beneficiaryRepo.getAddressById(m.getBenAddressId());
                if (a != null) addressByRegId.putIfAbsent(benRegId, a);
            }
        }
        Gson gson = new GsonBuilder().setDateFormat("MMM dd, yyyy h:mm:ss a").create();
        Map<Long, String> records = new LinkedHashMap<>();
        // The registration each address was looked up for is passed along, so the record is built
        // from that registration's mapping even when another registration shares the address ID.
        for (Map<String, Object> record : buildBeneficiaryRecords(new ArrayList<>(addressByRegId.values()),
                new ArrayList<>(addressByRegId.keySet()), authorisation)) {
            Object benRegId = record.get("BenRegId");
            if (benRegId != null) records.put(new BigInteger(benRegId.toString()).longValue(), gson.toJson(record));
        }
        return records;
    }

    private List<Map<String, Object>> buildBeneficiaryRecords(List<RMNCHMBeneficiaryaddress> addressList,
                                                              String authorisation) {
        return buildBeneficiaryRecords(addressList, null, authorisation);
    }

    // requestedRegIds, when given, holds the registration each address (same index) was looked up
    // for: the record is built from that registration's mapping, and the address is skipped if it
    // has none, instead of using the newest mapping at the address, which may belong to another
    // registration that shares the address ID.
    private List<Map<String, Object>> buildBeneficiaryRecords(List<RMNCHMBeneficiaryaddress> addressList,
                                                              List<Long> requestedRegIds,
                                                              String authorisation) {
        RMNCHHouseHoldDetails benHouseHoldRMNCH_ROBJ;
        RMNCHBeneficiaryDetailsRmnch benDetailsRMNCH_OBJ;
        RMNCHBornBirthDetails benBotnBirthRMNCH_ROBJ;

        RMNCHMBeneficiarydetail benDetailsOBJ;
        RMNCHMBeneficiaryAccount benAccountOBJ;
        RMNCHMBeneficiaryImage benImageOBJ;
        RMNCHMBeneficiaryaddress benAddressOBJ;
        RMNCHMBeneficiarycontact benContactOBJ;

        Map<String, Object> resultMap;
        ArrayList<Map<String, Object>> resultList = new ArrayList<>();

        // One query per table for the whole page; if it fails, every lookup below falls back to its
        // original per-beneficiary query.
        WorklistPagePrefetch.Page pf = null;
        try {
            pf = requestedRegIds == null ? worklistPagePrefetch.load(addressList)
                    : worklistPagePrefetch.load(addressList, new java.util.HashSet<>(requestedRegIds));
        } catch (Exception e) {
            logger.warn("Worklist page prefetch failed, using per-beneficiary queries: " + e.getMessage());
        }

        for (int idx = 0; idx < addressList.size(); idx++) {
            RMNCHMBeneficiaryaddress a = addressList.get(idx);
            // exception by-passing
            try {
                List<RMNCHMBeneficiarymapping> mappingsForAddress = pf != null ? pf.mappings(a.getId())
                        : beneficiaryRepo.getByAddressID(a.getId());
                if (requestedRegIds != null) {
                    Long wanted = requestedRegIds.get(idx);
                    mappingsForAddress = mappingsForAddress.stream()
                            .filter(mp -> mp.getBenRegId() != null && wanted != null
                                    && mp.getBenRegId().longValue() == wanted)
                            .limit(1).collect(Collectors.toList());
                    if (mappingsForAddress.isEmpty()) {
                        logger.warn("No mapping for benRegID=" + wanted + " at its address; record left out");
                    }
                }
                if(!mappingsForAddress.isEmpty()){
                    RMNCHMBeneficiarymapping m = mappingsForAddress.get(0);
                    if (m != null) {
                        benHouseHoldRMNCH_ROBJ = new RMNCHHouseHoldDetails();
                        benDetailsRMNCH_OBJ = new RMNCHBeneficiaryDetailsRmnch();
                        benBotnBirthRMNCH_ROBJ = new RMNCHBornBirthDetails();

                        benDetailsOBJ = new RMNCHMBeneficiarydetail();
                        benAccountOBJ = new RMNCHMBeneficiaryAccount();
                        benImageOBJ = new RMNCHMBeneficiaryImage();
                        benAddressOBJ = new RMNCHMBeneficiaryaddress();
                        benContactOBJ = new RMNCHMBeneficiarycontact();
                        Long regIdLong = m.getBenRegId() != null ? m.getBenRegId().longValue() : null;
                        // no m_benhealthidmapping row -> the original lookup returns an empty map too
                        Map<String, Object> healthDetails = (pf != null && regIdLong != null && !pf.hasHealthId(regIdLong))
                                ? new HashMap<>() : getBenHealthDetails(m.getBenRegId());
                        if (m.getBenDetailsId() != null) {
                            benDetailsOBJ = pf != null ? pf.detail(m.getBenDetailsId())
                                    : beneficiaryRepo.getDetailsById(m.getBenDetailsId());
                        }
                        if (m.getBenAccountID() != null) {
                            benAccountOBJ = pf != null ? pf.account(m.getBenAccountID())
                                    : beneficiaryRepo.getAccountById(m.getBenAccountID());
                        }
                        if (m.getBenImageId() != null) {
                            benImageOBJ = pf != null ? pf.image(m.getBenImageId())
                                    : beneficiaryRepo.getImageById(m.getBenImageId().longValue());
                        }
                        if (m.getBenAddressId() != null) {
                            benAddressOBJ = pf != null ? pf.address(m.getBenAddressId())
                                    : beneficiaryRepo.getAddressById(m.getBenAddressId());
                        }
                        if (m.getBenContactsId() != null) {
                            benContactOBJ = pf != null ? pf.contact(m.getBenContactsId())
                                    : beneficiaryRepo.getContactById(m.getBenContactsId());
                        }

                        BigInteger benID = null;
                        if (regIdLong != null) {
                            // more than one row: let the original single-result query decide, as before
                            benID = (pf != null && pf.benIds(regIdLong).size() <= 1)
                                    ? pf.benIds(regIdLong).stream().findFirst().orElse(null)
                                    : beneficiaryRepo.getBenIdFromRegID(regIdLong);
                        }

                        if (regIdLong != null) {
                            List<RMNCHBeneficiaryDetailsRmnch> detailsByRegID = pf != null ? pf.rmnch(regIdLong)
                                    : beneficiaryRepo.getDetailsByRegID(regIdLong);
                            if(!detailsByRegID.isEmpty()){
                                benDetailsRMNCH_OBJ = detailsByRegID.get(0);
                            }
                            benBotnBirthRMNCH_ROBJ = (pf != null && pf.bornBirth(regIdLong).size() <= 1)
                                    ? pf.bornBirth(regIdLong).stream().findFirst().orElse(null)
                                    : beneficiaryRepo.getBornBirthByRegID(regIdLong);

                            if (benDetailsRMNCH_OBJ != null && benDetailsRMNCH_OBJ.getHouseoldId() != null) {
                                List<RMNCHHouseHoldDetails> householdsById = pf != null
                                        ? pf.households(benDetailsRMNCH_OBJ.getHouseoldId())
                                        : houseHoldRepo.getByHouseHoldID(benDetailsRMNCH_OBJ.getHouseoldId());
                                if(!householdsById.isEmpty()){
                                    benHouseHoldRMNCH_ROBJ = householdsById.get(0);
                                }
                            }

                        }
                        if (benDetailsRMNCH_OBJ == null)
                            benDetailsRMNCH_OBJ = new RMNCHBeneficiaryDetailsRmnch();

                        // new mapping 30-06-2021
                        if (benDetailsOBJ.getMotherName() != null)
                            benDetailsRMNCH_OBJ.setMotherName(benDetailsOBJ.getMotherName());
                        if (benDetailsOBJ.getLiteracyStatus() != null)
                            benDetailsRMNCH_OBJ.setLiteracyStatus(benDetailsOBJ.getLiteracyStatus());

                        // current-living-details for the Non-HH mobile flow
                        if (benDetailsOBJ.getPlaceOfCurrentLiving() != null)
                            benDetailsRMNCH_OBJ.setPlaceOfCurrentLiving(benDetailsOBJ.getPlaceOfCurrentLiving());
                        if (benDetailsOBJ.getOtherPlaceOfCurrentLiving() != null)
                            benDetailsRMNCH_OBJ.setOtherPlaceOfCurrentLiving(benDetailsOBJ.getOtherPlaceOfCurrentLiving());
                        if (benDetailsOBJ.getInstitutionName() != null)
                            benDetailsRMNCH_OBJ.setInstitutionName(benDetailsOBJ.getInstitutionName());

                        // bank
                        if (benAccountOBJ.getNameOfBank() != null)
                            benDetailsRMNCH_OBJ.setNameOfBank(benAccountOBJ.getNameOfBank());
                        if (benAccountOBJ.getBranchName() != null)
                            benDetailsRMNCH_OBJ.setBranchName(benAccountOBJ.getBranchName());
                        if (benAccountOBJ.getIfscCode() != null)
                            benDetailsRMNCH_OBJ.setIfscCode(benAccountOBJ.getIfscCode());
                        if (benAccountOBJ.getBankAccount() != null)
                            benDetailsRMNCH_OBJ.setBankAccount(benAccountOBJ.getBankAccount());

                        // location
                        if (benAddressOBJ.getCountyid() != null)
                            benDetailsRMNCH_OBJ.setCountryId(benAddressOBJ.getCountyid());
                        if (benAddressOBJ.getPermCountry() != null)
                            benDetailsRMNCH_OBJ.setCountryName(benAddressOBJ.getPermCountry());

                        if (benAddressOBJ.getStatePerm() != null)
                            benDetailsRMNCH_OBJ.setStateId(benAddressOBJ.getStatePerm());
                        if (benAddressOBJ.getPermState() != null)
                            benDetailsRMNCH_OBJ.setStateName(benAddressOBJ.getPermState());

                        if (benAddressOBJ.getDistrictidPerm() != null) {
                            benDetailsRMNCH_OBJ.setDistrictid(benAddressOBJ.getDistrictidPerm());

                        }
                        if (benAddressOBJ.getDistrictnamePerm() != null) {
                            benDetailsRMNCH_OBJ.setDistrictname(benAddressOBJ.getDistrictnamePerm());

                        }

                        if (benAddressOBJ.getPermSubDistrictId() != null)
                            benDetailsRMNCH_OBJ.setBlockId(benAddressOBJ.getPermSubDistrictId());
                        if (benAddressOBJ.getPermSubDistrict() != null)
                            benDetailsRMNCH_OBJ.setBlockName(benAddressOBJ.getPermSubDistrict());

                        if (benAddressOBJ.getVillageidPerm() != null)
                            benDetailsRMNCH_OBJ.setVillageId(benAddressOBJ.getVillageidPerm());
                        if (benAddressOBJ.getVillagenamePerm() != null)
                            benDetailsRMNCH_OBJ.setVillageName(benAddressOBJ.getVillagenamePerm());

                        if (benAddressOBJ.getPermServicePointId() != null)
                            benDetailsRMNCH_OBJ.setServicePointID(benAddressOBJ.getPermServicePointId());
                        if (benAddressOBJ.getPermServicePoint() != null)
                            benDetailsRMNCH_OBJ.setServicePointName(benAddressOBJ.getPermServicePoint());

                        if (benAddressOBJ.getPermZoneID() != null)
                            benDetailsRMNCH_OBJ.setZoneID(benAddressOBJ.getPermZoneID());
                        if (benAddressOBJ.getPermZone() != null)
                            benDetailsRMNCH_OBJ.setZoneName(benAddressOBJ.getPermZone());

                        if (benAddressOBJ.getPermAddrLine1() != null)
                            benDetailsRMNCH_OBJ.setAddressLine1(benAddressOBJ.getPermAddrLine1());
                        if (benAddressOBJ.getPermAddrLine2() != null)
                            benDetailsRMNCH_OBJ.setAddressLine2(benAddressOBJ.getPermAddrLine2());
                        if (benAddressOBJ.getPermAddrLine3() != null)
                            benDetailsRMNCH_OBJ.setAddressLine3(benAddressOBJ.getPermAddrLine3());
                        if (benAddressOBJ.getPermPinCode() != null)
                            benDetailsRMNCH_OBJ.setPinCode(benAddressOBJ.getPermPinCode());

                        // -----------------------------------------------------------------------------

                        // related benids
                        if (benDetailsRMNCH_OBJ.getRelatedBeneficiaryIdsDB() != null) {

                            String[] relatedBenIDsString = benDetailsRMNCH_OBJ.getRelatedBeneficiaryIdsDB().split(",");
                            Long[] relatedBenIDs = new Long[relatedBenIDsString.length];
                            int pointer = 0;
                            for (String s : relatedBenIDsString) {
                                relatedBenIDs[pointer] = Long.valueOf(s);
                                pointer++;
                            }

                            benDetailsRMNCH_OBJ.setRelatedBeneficiaryIds(relatedBenIDs);
                        }
                        // ------------------------------------------------------------------------------

                        if (benDetailsOBJ.getCommunity() != null)
                            benDetailsRMNCH_OBJ.setCommunity(benDetailsOBJ.getCommunity());
                        if (benDetailsOBJ.getCommunityId() != null)
                            benDetailsRMNCH_OBJ.setCommunityId(benDetailsOBJ.getCommunityId());
                        if (benContactOBJ.getPreferredPhoneNum() != null)
                            benDetailsRMNCH_OBJ.setContact_number(benContactOBJ.getPreferredPhoneNum());

                        if (benDetailsOBJ.getDob() != null) {
                            benDetailsRMNCH_OBJ.setDob(benDetailsOBJ.getDob());
                        } else {
                            // i_beneficiarydetails.dob is null for Stop TB mobile registrations
                            // (Identity-API mapper commented out) — fall back to i_ben_flow_outreach.ben_dob
                            List<BenFlowStatus> flows = pf != null ? pf.flows(regIdLong)
                                    : benFlowStatusRepo.findByBeneficiaryRegID(m.getBenRegId().longValue());
                            if (!flows.isEmpty() && flows.get(0).getDob() != null)
                                benDetailsRMNCH_OBJ.setDob(flows.get(0).getDob());
                        }
                        if (benDetailsOBJ.getFatherName() != null)
                            benDetailsRMNCH_OBJ.setFatherName(benDetailsOBJ.getFatherName());
                        if (benDetailsOBJ.getFirstName() != null)
                            benDetailsRMNCH_OBJ.setFirstName(benDetailsOBJ.getFirstName());
                        if (benDetailsOBJ.getGender() != null)
                            benDetailsRMNCH_OBJ.setGender(benDetailsOBJ.getGender());
                        if (benDetailsOBJ.getGenderId() != null)
                            benDetailsRMNCH_OBJ.setGenderId(benDetailsOBJ.getGenderId());

                        if (benDetailsOBJ.getMaritalstatus() != null)
                            benDetailsRMNCH_OBJ.setMaritalstatus(benDetailsOBJ.getMaritalstatus());
                        if (benDetailsOBJ.getMaritalstatusId() != null)
                            benDetailsRMNCH_OBJ.setMaritalstatusId(benDetailsOBJ.getMaritalstatusId());
                        if (benDetailsOBJ.getMarriageDate() != null)
                            benDetailsRMNCH_OBJ.setMarriageDate(benDetailsOBJ.getMarriageDate());

                        if (benDetailsOBJ.getReligion() != null)
                            benDetailsRMNCH_OBJ.setReligion(benDetailsOBJ.getReligion());
                        if (benDetailsOBJ.getReligionID() != null)
                            benDetailsRMNCH_OBJ.setReligionID(benDetailsOBJ.getReligionID());
                        if (benDetailsOBJ.getSpousename() != null)
                            benDetailsRMNCH_OBJ.setSpousename(benDetailsOBJ.getSpousename());

                        if (benImageOBJ != null && benImageOBJ.getUser_image() != null)
                            benDetailsRMNCH_OBJ.setUser_image(benImageOBJ.getUser_image());

                        // new fields
                        benDetailsRMNCH_OBJ.setRegistrationDate(benDetailsOBJ.getCreatedDate());
                        if (benID != null)
                            benDetailsRMNCH_OBJ.setBenficieryid(benID.longValue());

                        if (benDetailsOBJ.getLastName() != null)
                            benDetailsRMNCH_OBJ.setLastName(benDetailsOBJ.getLastName());

                        if (benDetailsRMNCH_OBJ.getCreatedBy() == null)
                            if (benDetailsOBJ.getCreatedBy() != null)
                                benDetailsRMNCH_OBJ.setCreatedBy(benDetailsOBJ.getCreatedBy());

                        // age calculation
                        String ageDetails = "";
                        int age_val = 0;
                        String ageUnit = null;
                        if (benDetailsRMNCH_OBJ.getDob() != null) {

                            Date date = new Date(benDetailsRMNCH_OBJ.getDob().getTime());
                            Calendar cal = Calendar.getInstance();

                            cal.setTime(date);

                            int year = cal.get(Calendar.YEAR);
                            int month = cal.get(Calendar.MONTH) + 1;
                            int day = cal.get(Calendar.DAY_OF_MONTH);

                            java.time.LocalDate todayDate = java.time.LocalDate.now();
                            java.time.LocalDate birthdate = java.time.LocalDate.of(year, month, day);
                            Period p = Period.between(birthdate, todayDate);

                            int d = p.getDays();
                            int mo = p.getMonths();
                            int y = p.getYears();

                            if (y > 0) {
                                ageDetails = y + " years - " + mo + " months";
                                age_val = y;
                                ageUnit = (age_val > 1) ? "Years" : "Year";
                            } else {
                                if (mo > 0) {
                                    ageDetails = mo + " months - " + d + " days";
                                    age_val = mo;
                                    ageUnit = (age_val > 1) ? "Months" : "Month";
                                } else {
                                    ageDetails = d + " days";
                                    age_val = d;
                                    ageUnit = (age_val > 1) ? "Days" : "Day";
                                }
                            }

                        }

                        benDetailsRMNCH_OBJ.setAgeFull(ageDetails);
                        benDetailsRMNCH_OBJ.setAge(age_val);
                        if (ageUnit != null)
                            benDetailsRMNCH_OBJ.setAge_unit(ageUnit);

                        resultMap = new HashMap<>();
                        if (benHouseHoldRMNCH_ROBJ != null) {
                            if (benHouseHoldRMNCH_ROBJ.getAddress() == null
                                    && benAddressOBJ.getPermAddrLine1() != null)
                                benHouseHoldRMNCH_ROBJ.setAddress(benAddressOBJ.getPermAddrLine1());
                            resultMap.put("householdDetails", benHouseHoldRMNCH_ROBJ);
                        } else
                            resultMap.put("householdDetails", new HashMap<String, Object>());

                        if (benBotnBirthRMNCH_ROBJ != null)
                            resultMap.put("bornbirthDeatils", benBotnBirthRMNCH_ROBJ);
                        else
                            resultMap.put("bornbirthDeatils", new HashMap<String, Object>());

                        resultMap.put("beneficiaryDetails", benDetailsRMNCH_OBJ);
                        resultMap.put("abhaHealthDetails", healthDetails);
                        resultMap.put("houseoldId", benDetailsRMNCH_OBJ.getHouseoldId());
                        resultMap.put("benficieryid", benDetailsRMNCH_OBJ.getBenficieryid());
                        resultMap.put("isDeath", benDetailsRMNCH_OBJ.getIsDeath());
                        resultMap.put("isDeathValue", benDetailsRMNCH_OBJ.getIsDeathValue());
                        resultMap.put("dateOfDeath",benDetailsRMNCH_OBJ.getDateOfDeath());
                        resultMap.put("timeOfDeath", benDetailsRMNCH_OBJ.getTimeOfDeath());
                        resultMap.put("reasonOfDeath", benDetailsRMNCH_OBJ.getReasonOfDeath());
                        resultMap.put("reasonOfDeathId", benDetailsRMNCH_OBJ.getReasonOfDeathId());
                        resultMap.put("placeOfDeath", benDetailsRMNCH_OBJ.getPlaceOfDeath());
                        resultMap.put("placeOfDeathId", benDetailsRMNCH_OBJ.getPlaceOfDeathId());
                        resultMap.put("isSpouseAdded", benDetailsRMNCH_OBJ.getIsSpouseAdded());
                        resultMap.put("isChildrenAdded", benDetailsRMNCH_OBJ.getIsChildrenAdded());
                        resultMap.put("noOfchildren", benDetailsRMNCH_OBJ.getNoOfchildren());
                        resultMap.put("isMarried", benDetailsRMNCH_OBJ.getIsMarried());
                        resultMap.put("doYouHavechildren", benDetailsRMNCH_OBJ.getDoYouHavechildren());
                        resultMap.put("noofAlivechildren",benDetailsRMNCH_OBJ.getNoofAlivechildren());
                        resultMap.put("isDeactivate", benDetailsRMNCH_OBJ.getIsDeactivate() != null
                                ? benDetailsRMNCH_OBJ.getIsDeactivate()
                                : false
                        );
                        resultMap.put("economicStatus",benDetailsOBJ.getEconomicStatus());
                        resultMap.put("economicStatusId",benDetailsOBJ.getEconomicStatusId());
                        resultMap.put("residentialAreaId",benDetailsOBJ.getResidentialAreaId());
                        resultMap.put("residentialArea",benDetailsOBJ.getResidentialArea());
                        resultMap.put("address",benDetailsOBJ.getAddress());
                        resultMap.put("updateDate", benDetailsOBJ.getLastModDate());
                        resultMap.put("updatedBy", benDetailsOBJ.getModifiedBy());
                        resultMap.put("BenRegId", m.getBenRegId());

                        // occupation from i_beneficiarydetails
                        if (benDetailsOBJ != null && benDetailsOBJ.getOccupation() != null)
                            benDetailsRMNCH_OBJ.setOccupation(benDetailsOBJ.getOccupation());

                        // anthropometry from t_phy_anthropometry, vitals from t_phy_vitals — latest non-null
                        // value per field, so a later row with some columns empty doesn't hide older values.
                        // otherFields fills whatever is still missing (beneficiaries registered before
                        // Identity-API started writing these tables).
                        Long benRegIdLong = m.getBenRegId() != null ? m.getBenRegId().longValue() : null;
                        if (benRegIdLong != null) {
                            List<BenAnthropometryDetail> anthroList = pf != null ? pf.anthropometry(benRegIdLong)
                                    : benAnthropometryRepo.findByBeneficiaryRegIDOrderByCreatedDateDesc(benRegIdLong);
                            List<BenPhysicalVitalDetail> vitalList = pf != null ? pf.vitals(benRegIdLong)
                                    : benPhysicalVitalRepo.findByBeneficiaryRegIDOrderByCreatedDateDesc(benRegIdLong);

                            Map<String, Object> anthropometry = new HashMap<>();
                            for (BenAnthropometryDetail anthro : anthroList) {
                                if (anthro.getHeightCm() != null) anthropometry.putIfAbsent("height", anthro.getHeightCm());
                                if (anthro.getWeightKg() != null) anthropometry.putIfAbsent("weight", anthro.getWeightKg());
                                if (anthro.getBmi()      != null) anthropometry.putIfAbsent("bmi",    anthro.getBmi());
                            }
                            for (BenPhysicalVitalDetail vital : vitalList) {
                                if (vital.getTemperature()        != null) anthropometry.putIfAbsent("temperatureValue",    vital.getTemperature());
                                if (vital.getPulseRate()          != null) anthropometry.putIfAbsent("pulseRate",           vital.getPulseRate());
                                if (vital.getSystolicBP()         != null) anthropometry.putIfAbsent("systolicBP",          vital.getSystolicBP());
                                if (vital.getDiastolicBP()        != null) anthropometry.putIfAbsent("diastolicBP",         vital.getDiastolicBP());
                                if (vital.getBloodGlucoseRandom() != null) anthropometry.putIfAbsent("bloodGlucoseRandom",  vital.getBloodGlucoseRandom());
                            }

                            // fallback per field: registration otherFields
                            if (benDetailsOBJ != null && benDetailsOBJ.getOtherFields() != null) {
                                try {
                                    Map<?, ?> extraFields = new Gson().fromJson(benDetailsOBJ.getOtherFields(), Map.class);
                                    if (extraFields.get("weight") != null) anthropometry.putIfAbsent("weight", extraFields.get("weight"));
                                    if (extraFields.get("height") != null) anthropometry.putIfAbsent("height", extraFields.get("height"));
                                    if (extraFields.get("bmi")    != null) anthropometry.putIfAbsent("bmi",    extraFields.get("bmi"));
                                    if (extraFields.get("temperatureValue") != null) anthropometry.putIfAbsent("temperatureValue", extraFields.get("temperatureValue"));
                                } catch (Exception ex) {
                                    logger.warn("Could not parse otherFields for fallback anthropometry: " + benDetailsOBJ.getBeneficiaryDetailsId());
                                }
                            }
                            if (!anthropometry.isEmpty()) resultMap.put("anthropometry", anthropometry);
                        }

                        // Stop TB fields from ExtraFields
                        Map<String, Object> stopTBDetails = new HashMap<>();
                        if (benDetailsOBJ != null && benDetailsOBJ.getOtherFields() != null) {
                            try {
                                Map<?, ?> extraFields = new Gson().fromJson(benDetailsOBJ.getOtherFields(), Map.class);

                                if (extraFields.containsKey("personFrom")) stopTBDetails.put("personFrom", extraFields.get("personFrom"));
                                if (extraFields.containsKey("caseFindingType")) stopTBDetails.put("caseFindingType", extraFields.get("caseFindingType"));
                                if (extraFields.containsKey("isMobileAvailable")) stopTBDetails.put("isMobileAvailable", extraFields.get("isMobileAvailable"));
                                if (extraFields.containsKey("tuId")) stopTBDetails.put("tuId", extraFields.get("tuId"));
                                if (extraFields.containsKey("tuName")) stopTBDetails.put("tuName", extraFields.get("tuName"));

                                // economicStatus and residentialArea into beneficiaryDetails
                                if (extraFields.containsKey("economicStatus")) benDetailsRMNCH_OBJ.setEconomicStatus((String) extraFields.get("economicStatus"));
                                if (extraFields.containsKey("economicStatusId")) benDetailsRMNCH_OBJ.setEconomicStatusId(((Number) extraFields.get("economicStatusId")).intValue());
                                if (extraFields.containsKey("residentialArea")) benDetailsRMNCH_OBJ.setResidentialArea((String) extraFields.get("residentialArea"));
                                if (extraFields.containsKey("residentialAreaId")) benDetailsRMNCH_OBJ.setResidentialAreaId(((Number) extraFields.get("residentialAreaId")).intValue());
                            } catch (Exception ex) {
                                logger.warn("Could not parse ExtraFields for benDetailsId: " + benDetailsOBJ.getBeneficiaryDetailsId());
                            }
                        }
                        if (!stopTBDetails.isEmpty()) resultMap.put("stopTBDetails", stopTBDetails);

                        // adding asha id / created by - user id
                        if (benAddressOBJ.getCreatedBy() != null) {
                            String createdBy = benAddressOBJ.getCreatedBy();
                            Integer userID;
                            if (pf != null && pf.userIdCache().containsKey(createdBy)) {
                                userID = pf.userIdCache().get(createdBy);
                            } else {
                                userID = beneficiaryRepo.getUserIDByUserName(createdBy);
                                if (pf != null) pf.userIdCache().put(createdBy, userID);
                            }
                            if (userID != null && userID > 0)
                                resultMap.put("ashaId", userID);
                        }
                        // get HealthID of ben: read locally (same table FHIR-API reads), only when a mapping exists
                        if (regIdLong != null) {
                            if (pf != null) {
                                if (pf.hasHealthId(regIdLong)) putLocalHealthId(regIdLong, resultMap);
                            } else {
                                fetchHealthIdByBenRegID(regIdLong, authorisation, resultMap);
                            }
                        }

                        resultList.add(resultMap);

                    } else {
                        // mapping not available
                    }
                }

            } catch (Exception e) {
                logger.info("Error for ben :"+e.getMessage());
                logger.info("Error for ben :"+e);
                logger.error("error for addressID :" + e.getMessage() + a.getId() + " and vanID : " + a.getVanID());
            }
        }
        return resultList;
    }


    private Map<String, Object> getBenHealthDetails(BigInteger benRegId) {
        Map<String, Object> healthDetails = new HashMap<>();
        if (null != benRegId) {
            Object[] benHealthIdNumber = beneficiaryRepo.getBenHealthIdNumber(benRegId);
            if (benHealthIdNumber != null && benHealthIdNumber.length > 0) {
                Object[] healthData = (Object[]) benHealthIdNumber[0];
                String healthIdNumber = healthData[0] != null ? healthData[0].toString() : null;
                String healthId = healthData[1] != null ? healthData[1].toString() : null;

                if (null != healthIdNumber) {
                    List<Object[]> health = beneficiaryRepo.getBenHealthDetails(healthIdNumber);
                    if (health != null && !health.isEmpty()) {
                        for (Object[] objects : health) {
                            healthDetails.put("HealthID", objects[0]);
                            healthDetails.put("HealthIdNumber", objects[1]);
                            healthDetails.put("isNewAbha", objects[2]);
                        }
                    } else {
                        healthDetails.put("HealthIdNumber", healthIdNumber);
                        healthDetails.put("HealthID", healthId);
                        healthDetails.put("isNewAbha", null);
                    }
                }
            }
        }
        return healthDetails;
    }

    private Map<String, Object> getBenBenVisitDetails(BigInteger benRegId) {
        Map<String, Object> healthDetails = new HashMap<>();
        if (null != benRegId) {
            String benHealthIdNumber = String.valueOf(beneficiaryRepo.getBenHealthIdNumber(benRegId));
            if (null != benHealthIdNumber) {
                ArrayList<Object[]> health = beneficiaryRepo.getBenHealthDetails(benHealthIdNumber);
                for (Object[] objects : health) {
                    healthDetails.put("HealthID", objects[0]);
                    healthDetails.put("HealthIdNumber", objects[1]);
                    healthDetails.put("isNewAbha", objects[2]);
                }
            }
        }
        return healthDetails;
    }

    // Mirrors FHIR-API HealthIDServiceImpl.getBenHealthID: every m_benhealthidmapping row, with healthId
    // replaced by t_healthid.HealthId when that is filled; the last row wins, as in fetchHealthIdByBenRegID.
    private void putLocalHealthId(Long benRegID, Map<String, Object> resultMap) {
        for (Object[] row : beneficiaryRepo.getHealthIdMappingRows(benRegID)) {
            String healthId = row[0] != null ? row[0].toString() : null;
            String healthIdNumber = row[1] != null ? row[1].toString() : null;
            if (healthIdNumber != null) {
                List<String> fromHealthIdTable = beneficiaryRepo.getHealthIdByNumber(healthIdNumber);
                if (!fromHealthIdTable.isEmpty() && fromHealthIdTable.get(0) != null && !fromHealthIdTable.get(0).isEmpty())
                    healthId = fromHealthIdTable.get(0);
            }
            if (healthId != null) resultMap.put("healthId", healthId);
            if (healthIdNumber != null) resultMap.put("healthIdNumber", healthIdNumber);
        }
    }

    public void fetchHealthIdByBenRegID(Long benRegID, String authorization, Map<String, Object> resultMap) {
        Map<String, Long> requestMap = new HashMap<String, Long>();
        requestMap.put("beneficiaryRegID", benRegID);
        requestMap.put("beneficiaryID", null);
        JsonParser jsnParser = new JsonParser();
        HttpUtils utils = new HttpUtils();
        List<String> result = null;
        try {
            HashMap<String, Object> header = new HashMap<String, Object>();
            header.put("Authorization", authorization);
            String responseStr = utils.post(fhirUrl + "/"
                    + getHealthID, new Gson().toJson(requestMap), header);
            JsonElement jsnElmnt = jsnParser.parse(responseStr);
            JsonObject jsnOBJ = new JsonObject();
            jsnOBJ = jsnElmnt.getAsJsonObject();
            if (jsnOBJ.get("data") != null && jsnOBJ.get("data").getAsJsonObject().get("BenHealthDetails") != null) {
                result = new ArrayList<String>();
                BenHealthIDDetails[] ben = InputMapper.gson().fromJson(
                        new Gson().toJson(jsnOBJ.get("data").getAsJsonObject().get("BenHealthDetails")),
                        BenHealthIDDetails[].class);
                for (BenHealthIDDetails value : ben) {
                    if (value.getHealthId() != null)
                        resultMap.put("healthId", value.getHealthId());
                    if (value.getHealthIdNumber() != null)
                        resultMap.put("healthIdNumber", value.getHealthIdNumber());
                }
            }

        } catch (Exception e) {
            logger.info("Error while fetching ABHA" + e.getMessage());
//			return null;
        }

//		return result;

    }


    @Override
    public String saveEyeCheckupVsit(List<EyeCheckupRequestDTO> eyeCheckupRequestDTOS, String token) {

        try {
            for (EyeCheckupRequestDTO dto : eyeCheckupRequestDTOS) {
                EyeCheckupVisit visit = new EyeCheckupVisit();

                visit.setBeneficiaryId(dto.getBeneficiaryId());
                visit.setHouseholdId(dto.getHouseHoldId());
                visit.setUserId(jwtUtil.extractUserId(token));
                visit.setCreatedBy(dto.getUserName());

                EyeCheckupListDTO f = dto.getFields();

                visit.setSymptomsObserved(f.getSymptomsAsString());

                String upload = f.getDischarge_summary_upload();
                visit.setDischargeSummaryUpload(
                        (upload != null && !upload.equalsIgnoreCase("null")) ? upload : null
                );

                visit.setVisitDate(LocalDate.parse(f.getVisit_date(), FORMATTER));

                visit.setDateOfSurgery(f.getDate_of_surgery());


                visit.setEyeAffected(f.getEye_affected());
                visit.setReferredTo(f.getReferred_to());
                visit.setFollowUpStatus(f.getFollow_up_status());

                eyeCheckUpVisitRepo.save(visit);
                if (visit.getReferredTo() != null) {
                    if (visit.getReferredTo().equals("Govt Public Facility")) {
                        LocalDate localDate = visit.getVisitDate();

                        Timestamp visitDate = Timestamp.valueOf(localDate.atStartOfDay());
                        incentiveLogicService.incentiveForEyeSurgeyReferGovtHospital(visit.getBeneficiaryId(), visitDate, visitDate, visit.getUserId());
                    }

                    if (visit.getReferredTo().equals("Private Facility")) {
                        LocalDate localDate = visit.getVisitDate();

                        Timestamp visitDate = Timestamp.valueOf(localDate.atStartOfDay());
                        incentiveLogicService.incentiveForEyeSurgeyReferPrivateHospital(visit.getBeneficiaryId(), visitDate, visitDate, visit.getUserId());
                    }
                }

            }

            return "Eye checkup data saved successfully.";

        } catch (DateTimeParseException e) {
            e.printStackTrace();
            throw new RuntimeException("Invalid date format. Expected dd-MM-yyyy. " + e.getMessage());

        } catch (Exception e) {
            e.printStackTrace();
            throw new RuntimeException("Failed to save eye checkup data: " + e.getMessage());
        }
    }

    @Override
    public List<EyeCheckupRequestDTO> getEyeCheckUpVisit(GetBenRequestHandler request,String token) {
        String createdBy = null;
        try {
            createdBy = userService.getUserDetail(jwtUtil.extractUserId(token)).getUserName();
        } catch (Exception e) {
            logger.error("Error extracting userId from token: " + e.getMessage());
        }
        List<EyeCheckupVisit> visits = eyeCheckUpVisitRepo.findByCreatedBy(createdBy);

        return visits.stream().map(v -> {
            EyeCheckupRequestDTO dto = new EyeCheckupRequestDTO();
            dto.setId(v.getId());
            dto.setEyeSide(v.getEyeAffected());
            dto.setBeneficiaryId(v.getBeneficiaryId());
            dto.setHouseHoldId(v.getHouseholdId());
            dto.setUserName(v.getCreatedBy());
            dto.setVisitDate(v.getVisitDate().format(FORMATTER));

            EyeCheckupListDTO fields = new EyeCheckupListDTO();
            fields.setVisit_date(v.getVisitDate().format(FORMATTER));
            fields.setSymptoms_observed(v.getSymptomsObserved());
            fields.setEye_affected(v.getEyeAffected());
            fields.setReferred_to(v.getReferredTo());
            fields.setFollow_up_status(v.getFollowUpStatus());
            fields.setDate_of_surgery(v.getDateOfSurgery());
            fields.setDischarge_summary_upload(v.getDischargeSummaryUpload());


            dto.setFields(fields);
            if (v.getReferredTo() != null) {
                if (v.getReferredTo().equals("Govt Public Facility")) {
                    LocalDate localDate = v.getVisitDate();

                    Timestamp visitDate = Timestamp.valueOf(localDate.atStartOfDay());
                    incentiveLogicService.incentiveForEyeSurgeyReferGovtHospital(v.getBeneficiaryId(), visitDate, visitDate, v.getUserId());
                }

                if (v.getReferredTo().equals("Private Facility")) {
                    LocalDate localDate = v.getVisitDate();

                    Timestamp visitDate = Timestamp.valueOf(localDate.atStartOfDay());
                    incentiveLogicService.incentiveForEyeSurgeyReferPrivateHospital(v.getBeneficiaryId(), visitDate, visitDate, v.getUserId());
                }
            }

            return dto;
        }).collect(Collectors.toList());
    }


}
