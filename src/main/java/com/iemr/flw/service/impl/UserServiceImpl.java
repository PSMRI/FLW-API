package com.iemr.flw.service.impl;

import com.iemr.flw.domain.iemr.User;
import com.iemr.flw.dto.iemr.UserServiceRoleDTO;
import com.iemr.flw.dto.iemr.VillageDetailDTO;
import com.iemr.flw.repo.iemr.EmployeeMasterRepo;
import com.iemr.flw.repo.iemr.UserServiceRoleRepo;
import com.iemr.flw.service.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;

@Service
public class UserServiceImpl implements UserService {

    private final Logger logger = LoggerFactory.getLogger(UserServiceImpl.class);

    @Autowired
    private UserServiceRoleRepo userServiceRoleRepo;

    @Autowired
    private EmployeeMasterRepo employeeMasterRepo;

    @Autowired
    private FacilityDataService facilityDataService;

    public UserServiceRoleDTO getUserDetail(Integer userId) {
        logger.info("calling getUserRole for userId: " + userId);
        List<UserServiceRoleDTO> roles = userServiceRoleRepo.getUserRole(userId);
        if (roles == null || roles.isEmpty()) {
            throw new IllegalStateException("No active role mapping for userId " + userId);
        }
        // A user can have several mapping rows. Taking whichever came first dropped the villages
        // on the others; use the STOP-TB (Nikshay) row when there is one, and the villages of
        // every row for that same service.
        UserServiceRoleDTO userRole = primaryRole(userId, roles);
        mergeVillages(userRole, roles);
        userRole.setFacilityData(facilityDataService.buildFacilityData(userId, userRole.getRoleName()));
        userRole.setGamification(getGamification(userId));

        // Two different villages can legitimately share the same name (confirmed live:
        // Nikshay village IDs 275135 and 275136 are both named "Sanapindapadar", under
        // two different facilities in Boriguma block, Koraput). The mobile app's village
        // dropdown displays villageName only, so a user has no way to tell which one
        // they're picking - selecting the wrong one loads zero HH records for that
        // village, since worklists filter by ID, not name. Append the ID into each name
        // segment so duplicates are visually distinguishable. Response shape is
        // unchanged - still two parallel comma-separated strings - so this needs zero
        // mobile app changes: it just displays whatever text is in the name string
        // (confirmed against ServiceLocationViewModel/BindingUtils.setSpinnerItems -
        // plain ArrayAdapter, selection is by array position, not by name content).
        String mergedVillageIds = userRole.getVillageId();
        String mergedVillageNames = userRole.getVillageName();
        userRole.setVillageName(appendVillageIds(userRole.getVillageId(), userRole.getVillageName()));

        // Stop TB / Nikshay — additive only. This naturally returns nothing for
        // any user whose rows don't have NikshayTUID set, i.e. every non-Stop-TB
        // user. Fetched first so the district-by-block patch below can tell
        // Stop TB users apart and skip them.
        List<Object[]> nikshayRows = userServiceRoleRepo.getNikshayMappingRows(userId, userRole.getProviderServiceMapId());
        boolean isStopTBUser = nikshayRows != null && !nikshayRows.isEmpty();

        // Stop TB's BlockId holds a Nikshay TU ID, not an AMRIT BlockID -
        // joining it against m_districtblock/m_district (what
        // getDistrictByBlockId does) would resolve to whatever AMRIT
        // district happens to share that same numeric ID by coincidence,
        // not real data. Skip this patch for Stop TB users.
        if (!isStopTBUser && userRole.getWorkingDistrictId() == null && userRole.getBlockId() != null) {
            List<Object[]> districtResults = userServiceRoleRepo.getDistrictByBlockId(userRole.getBlockId());
            if (districtResults != null && !districtResults.isEmpty()) {
                Object[] district = districtResults.get(0);
                if (district != null && district.length == 2) {
                    userRole.setWorkingDistrictId(((Number) district[0]).intValue());
                    userRole.setWorkingDistrictName((String) district[1]);
                }
            }
        }

        if (isStopTBUser) {
            TreeSet<Integer> tuIds = new TreeSet<>();
            TreeSet<Integer> facilityIds = new TreeSet<>();
            Integer districtId = null;
            Integer teamId = null;
            for (Object[] row : nikshayRows) {
                addCsvIds((String) row[0], tuIds);
                addCsvIds((String) row[1], facilityIds);
                if (districtId == null && row[2] != null) {
                    districtId = ((Number) row[2]).intValue();
                }
                if (teamId == null && row.length > 3 && row[3] != null) {
                    teamId = ((Number) row[3]).intValue();
                }
            }

            // One indexed primary-key IN lookup per master table (a user can have
            // hundreds of facilities; the masters hold lakhs of rows).
            Map<Integer, Object[]> tuRows = tuIds.isEmpty() ? Map.of()
                    : toIdRowMap(userServiceRoleRepo.findNikshayTuNames(tuIds));
            Map<Integer, Object[]> facilityRows = facilityIds.isEmpty() ? Map.of()
                    : toIdRowMap(userServiceRoleRepo.findNikshayFacilityNames(facilityIds));

            userRole.setTuId(joinIds(tuIds));
            userRole.setTuName(joinColumn(tuIds, tuRows, 1));
            userRole.setTuCode(joinColumn(tuIds, tuRows, 2));
            userRole.setHealthFacilityId(joinIds(facilityIds));
            userRole.setHealthFacilityName(joinColumn(facilityIds, facilityRows, 1));
            userRole.setHealthFacilityNikshayCode(joinColumn(facilityIds, facilityRows, 2));
            userRole.setHealthFacilityCode(joinColumn(facilityIds, facilityRows, 3));

            if (teamId != null) {
                userRole.setTeamId(teamId);
                userRole.setTeamName(userServiceRoleRepo.findVanName(teamId));
            }

            // Stop TB never sets WorkingLocationID, so workingDistrictId/Name
            // (derived from it) are always null. DistrictID sits directly on
            // the mapping row instead - Stop TB has no "work location"
            // indirection layer the way other servicelines do, so read it
            // straight from there rather than trying to derive it.
            if (districtId != null) {
                userRole.setWorkingDistrictId(districtId);
                userRole.setWorkingDistrictName(userServiceRoleRepo.findNikshayDistrictName(districtId));
            }

            // AMM-2568: village-level Pincode so the app can fill it in.
            // Never fails login: on any error the field is left out and the app asks the user.
            try {
                List<VillageDetailDTO> villageDetails = buildVillageDetails(mergedVillageIds, mergedVillageNames);
                if (!villageDetails.isEmpty()) {
                    userRole.setVillageDetails(villageDetails);
                }
            } catch (Exception e) {
                logger.error("Could not load village details for userId {}: {}", userId, e.getMessage(), e);
            }
        }

        return userRole;
    }


    private Map<String, Object> getGamification(Integer userID) {
        User user = employeeMasterRepo.findUserByUserID(userID);

        if (user == null) {
            new RuntimeException("User not found") ;
        }

        Map<String, Object> gamification = new HashMap<>();
        Map<String, Object> mechanics = new HashMap<>();

        gamification.put("enabled",
                user != null && Boolean.TRUE.equals(user.getGamificationEnabled()));

        mechanics.put("badges",
                user != null && Boolean.TRUE.equals(user.getBadgesMechanics()));

        mechanics.put("monthlyRecap",
                user != null && Boolean.TRUE.equals(user.getMonthlyRecapMechanics()));

        mechanics.put("eveningNotifications",
                user != null && Boolean.TRUE.equals(user.getEveningNotifications()));

        mechanics.put("consistencyDashboard",
                user != null && Boolean.TRUE.equals(user.getConsistencyDashboard()));

        gamification.put("mechanics", mechanics);

        return gamification;
    }

    // Large districts map tens of thousands of villages to one user; keep each IN list bounded.
    private static final int VILLAGE_LOOKUP_CHUNK = 1000;

    // One entry per assigned village, in the order of villageId (empty when there are none). A pincode
    // the village master doesn't hold (or a village missing from it) is returned as null.
    private List<VillageDetailDTO> buildVillageDetails(String villageIdCsv, String villageNameCsv) {
        if (villageIdCsv == null || villageIdCsv.isBlank()) {
            return Collections.emptyList();
        }
        String[] ids = villageIdCsv.split(",", -1);
        String[] names = villageNameCsv == null ? new String[0] : villageNameCsv.split(",", -1);

        LinkedHashMap<Integer, String> assigned = new LinkedHashMap<>();
        for (int i = 0; i < ids.length; i++) {
            try {
                Integer id = Integer.valueOf(ids[i].trim());
                String name = (names.length == ids.length) ? names[i].trim() : null;
                assigned.putIfAbsent(id, name);
            } catch (NumberFormatException ignored) {
                // skip malformed entries rather than fail the whole login
            }
        }
        if (assigned.isEmpty()) {
            return Collections.emptyList();
        }

        Map<Integer, Object[]> masterRows = loadVillageMasterRows(new ArrayList<>(assigned.keySet()));

        List<VillageDetailDTO> details = new ArrayList<>(assigned.size());
        List<Integer> notInMaster = new ArrayList<>();
        for (Map.Entry<Integer, String> village : assigned.entrySet()) {
            Integer villageId = village.getKey();
            Object[] row = masterRows.get(villageId);
            if (row == null) {
                notInMaster.add(villageId);
                details.add(new VillageDetailDTO(villageId, village.getValue(), null, null, null));
            } else {
                details.add(toVillageDetail(villageId, village.getValue(), row));
            }
        }
        if (!notInMaster.isEmpty()) {
            logger.warn("{} assigned village(s) not found in m_nikshay_village: {}", notInMaster.size(),
                    notInMaster.size() > 20 ? notInMaster.subList(0, 20) + "..." : notInMaster);
        }
        return details;
    }

    // row = {NikshayVillageID, VillageName, PinCode, TUName, FacilityName}. A blank pincode is returned as
    // null so the app asks the user instead. Residential Area is not held at village level yet, so it is
    // always null. TU / facility names are display labels only.
    private VillageDetailDTO toVillageDetail(Integer villageId, String assignedName, Object[] row) {
        String masterName = row[1] == null ? null : row[1].toString().trim();
        String pinCode = row[2] == null ? null : row[2].toString().trim();
        if (pinCode != null && pinCode.isEmpty()) {
            pinCode = null;
        }
        return new VillageDetailDTO(villageId,
                masterName == null || masterName.isEmpty() ? assignedName : masterName,
                pinCode, null, null,
                labelText(row, 3), labelText(row, 4));
    }

    // Text of an optional column without commas (see withoutCommas); null when absent or blank.
    private static String labelText(Object[] row, int index) {
        if (row.length <= index || row[index] == null) {
            return null;
        }
        String text = withoutCommas(row[index].toString());
        return text.isEmpty() ? null : text;
    }

    // Village master rows by village ID, looked up in bounded chunks.
    private Map<Integer, Object[]> loadVillageMasterRows(List<Integer> idList) {
        Map<Integer, Object[]> masterRows = new HashMap<>();
        for (int from = 0; from < idList.size(); from += VILLAGE_LOOKUP_CHUNK) {
            List<Integer> chunk = idList.subList(from, Math.min(from + VILLAGE_LOOKUP_CHUNK, idList.size()));
            for (Object[] row : userServiceRoleRepo.findNikshayVillageDetails(new ArrayList<>(chunk))) {
                masterRows.put(((Number) row[0]).intValue(), row);
            }
        }
        return masterRows;
    }

    private UserServiceRoleDTO primaryRole(Integer userId, List<UserServiceRoleDTO> roles) {
        if (roles.size() == 1) return roles.get(0);
        for (UserServiceRoleDTO role : roles) {
            List<Object[]> nikshay = userServiceRoleRepo.getNikshayMappingRows(userId, role.getProviderServiceMapId());
            if (nikshay != null && !nikshay.isEmpty()) return role;
        }
        return roles.get(0);
    }

    // Unions the parallel villageId/villageName lists of every row for the chosen row's service,
    // keeping first-seen order and one entry per village ID. Rows whose two lists don't line up
    // are left out of the merge rather than risk pairing an ID with the wrong name.
    private void mergeVillages(UserServiceRoleDTO userRole, List<UserServiceRoleDTO> roles) {
        java.util.LinkedHashMap<String, String> byId = new java.util.LinkedHashMap<>();
        for (UserServiceRoleDTO role : roles) {
            if (!java.util.Objects.equals(role.getProviderServiceMapId(), userRole.getProviderServiceMapId())) continue;
            if (role.getVillageId() == null || role.getVillageId().isBlank()
                    || role.getVillageName() == null || role.getVillageName().isBlank()) continue;
            String[] ids = role.getVillageId().split(",", -1);
            String[] names = role.getVillageName().split(",", -1);
            if (ids.length != names.length) continue;
            for (int i = 0; i < ids.length; i++) {
                if (!ids[i].isBlank()) byId.putIfAbsent(ids[i].trim(), names[i].trim());
            }
        }
        if (byId.isEmpty()) return;
        userRole.setVillageId(String.join(",", byId.keySet()));
        userRole.setVillageName(String.join(",", byId.values()));
    }

    // Zips the parallel villageId/villageName comma lists and rejoins each pair as
    // "name (id)", e.g. "Sanapindapadar,Sanapindapadar" + "275135,275136" becomes
    // "Sanapindapadar (275135),Sanapindapadar (275136)". Falls back to the original,
    // unmodified villageName on any shape mismatch (null/blank, or unequal segment
    // counts between the two lists) rather than risk emitting a malformed string.
    private String appendVillageIds(String villageId, String villageName) {
        if (villageId == null || villageId.isBlank() || villageName == null || villageName.isBlank()) {
            return villageName;
        }
        String[] ids = villageId.split(",", -1);
        String[] names = villageName.split(",", -1);
        if (ids.length != names.length) {
            logger.warn("villageId/villageName segment count mismatch ({} vs {}); leaving villageName unmodified",
                    ids.length, names.length);
            return villageName;
        }
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < names.length; i++) {
            if (i > 0) {
                result.append(",");
            }
            result.append(names[i].trim()).append(" (").append(ids[i].trim()).append(")");
        }
        return result.toString();
    }

    private void addCsvIds(String csv, Collection<Integer> target) {
        if (csv == null || csv.isBlank()) {
            return;
        }
        for (String id : csv.split(",")) {
            try {
                target.add(Integer.valueOf(id.trim()));
            } catch (NumberFormatException ignored) {
                // skip malformed entries rather than fail the whole login
            }
        }
    }

    private Map<Integer, Object[]> toIdRowMap(List<Object[]> rows) {
        Map<Integer, Object[]> map = new HashMap<>();
        for (Object[] row : rows) {
            map.put(((Number) row[0]).intValue(), row);
        }
        return map;
    }

    private String joinIds(Collection<Integer> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    // Joins one column of the looked-up rows in the same order as the IDs, so the lists stay parallel;
    // "" for a missing row or a null value.
    private String joinColumn(Collection<Integer> ids, Map<Integer, Object[]> rows, int column) {
        return ids.stream().map(id -> {
            Object[] row = rows.get(id);
            Object value = row == null || row.length <= column ? null : row[column];
            return value == null ? "" : withoutCommas(value.toString());
        }).collect(Collectors.joining(","));
    }

    // STOP-716: the app splits these lists on "," and drops the whole list when the counts differ, so a
    // name such as "ravi medical & general stores," hid every facility. Commas inside a value are removed.
    private static String withoutCommas(String value) {
        return value.replace(',', ' ').replaceAll("\\s+", " ").trim();
    }
}
