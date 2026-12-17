package com.iemr.flw.service.impl;

import com.iemr.flw.dto.iemr.UserServiceRoleDTO;
import com.iemr.flw.dto.iemr.VillageDetailDTO;
import com.iemr.flw.repo.iemr.UserServiceRoleRepo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

class UserServiceImplTest {
    private static final int PSM = 1745;

    @Mock
    private UserServiceRoleRepo userServiceRoleRepo;

    @Mock
    private FacilityDataService facilityDataService;

    @InjectMocks
    private UserServiceImpl userService;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
    }

    private UserServiceRoleDTO role(String villageIds, String villageNames) {
        UserServiceRoleDTO dto = new UserServiceRoleDTO();
        dto.setProviderServiceMapId(PSM);
        dto.setVillageId(villageIds);
        dto.setVillageName(villageNames);
        return dto;
    }

    // A Stop TB user mapped to the given Nikshay row {NikshayTUID, NikshayFacilityID, DistrictID, VanID}.
    private void stopTbUser(int userId, UserServiceRoleDTO dto, Object[] nikshayRow) {
        when(userServiceRoleRepo.getUserRole(userId)).thenReturn(Collections.singletonList(dto));
        List<Object[]> nikshayRows = new ArrayList<>();
        nikshayRows.add(nikshayRow);
        when(userServiceRoleRepo.getNikshayMappingRows(userId, PSM)).thenReturn(nikshayRows);
        when(userServiceRoleRepo.findNikshayTuNames(any())).thenReturn(Collections.emptyList());
        when(userServiceRoleRepo.findNikshayFacilityNames(any())).thenReturn(Collections.emptyList());
        when(userServiceRoleRepo.findNikshayVillageDetails(anyCollection())).thenReturn(Collections.emptyList());
    }

    private void stopTbUser(int userId, UserServiceRoleDTO dto) {
        stopTbUser(userId, dto, new Object[]{"10", "20", null, null});
    }

    // Village master row {NikshayVillageID, VillageName, PinCode}.
    private static Object[] village(int id, String name, String pinCode) {
        return new Object[]{id, name, pinCode};
    }

    private void villageRows(Object[]... rows) {
        List<Object[]> list = new ArrayList<>();
        Collections.addAll(list, rows);
        when(userServiceRoleRepo.findNikshayVillageDetails(anyCollection())).thenReturn(list);
    }

    @Test
    void getUserDetail_returnsUserRole() {
        UserServiceRoleDTO dto = new UserServiceRoleDTO();
        when(userServiceRoleRepo.getUserRole(123)).thenReturn(Collections.singletonList(dto));
        UserServiceRoleDTO result = userService.getUserDetail(123);
        assertSame(dto, result);
        verify(userServiceRoleRepo).getUserRole(123);
    }

    @Test
    void getUserDetail_emptyList_throwsException() {
        when(userServiceRoleRepo.getUserRole(456)).thenReturn(Collections.emptyList());
        assertThrows(IllegalStateException.class, () -> userService.getUserDetail(456));
    }

    // STOP-716: facility names with a comma made the app drop the whole facility list.
    @Test
    void facilityNamesWithCommas_keepOneNamePerId() {
        stopTbUser(7, role("1", "A"), new Object[]{"10", "20,21,22", null, null});
        List<Object[]> tus = new ArrayList<>();
        tus.add(new Object[]{10, "DEODURGA, 1", "KA-TU-1"});
        when(userServiceRoleRepo.findNikshayTuNames(any())).thenReturn(tus);
        List<Object[]> facilities = new ArrayList<>();
        facilities.add(new Object[]{20, "ravi medical & general stores,", "N20", "F20"});
        facilities.add(new Object[]{21, "sri. sugureshwar stores, sri. sharanagouda", "N21", null});
        facilities.add(new Object[]{22, "PHC Arakera", "N22", "F22"});
        when(userServiceRoleRepo.findNikshayFacilityNames(any())).thenReturn(facilities);

        UserServiceRoleDTO result = userService.getUserDetail(7);

        assertEquals("20,21,22", result.getHealthFacilityId());
        assertEquals("ravi medical & general stores,sri. sugureshwar stores sri. sharanagouda,PHC Arakera",
                result.getHealthFacilityName());
        assertEquals(3, result.getHealthFacilityName().split(",", -1).length);
        assertEquals("F20,,F22", result.getHealthFacilityCode());
        assertEquals("DEODURGA 1", result.getTuName());
    }

    @Test
    void teamName_comesFromTheUsersVan() {
        stopTbUser(8, role("1", "A"), new Object[]{"10", "20", null, 428});
        when(userServiceRoleRepo.findVanName(428)).thenReturn("KA Van M1");

        UserServiceRoleDTO result = userService.getUserDetail(8);

        assertEquals(428, result.getTeamId());
        assertEquals("KA Van M1", result.getTeamName());
    }

    @Test
    void teamName_notSentWhenNoTeamIsMapped() {
        stopTbUser(9, role("1", "A"));

        UserServiceRoleDTO result = userService.getUserDetail(9);

        assertNull(result.getTeamId());
        assertNull(result.getTeamName());
        verify(userServiceRoleRepo, never()).findVanName(any());
    }

    // AMM-2568: village-level Pincode.
    @Test
    void villageDetails_carryMasterValues_andNullWhereMasterHasNone() {
        stopTbUser(1, role("6677,9625", "Advi Khanapur,Alkur"));
        villageRows(village(6677, "Advi Khanapur", "506001"), village(9625, "Alkur", null));

        UserServiceRoleDTO result = userService.getUserDetail(1);

        // existing fields unchanged
        assertEquals("6677,9625", result.getVillageId());
        assertEquals("Advi Khanapur (6677),Alkur (9625)", result.getVillageName());

        List<VillageDetailDTO> details = result.getVillageDetails();
        assertEquals(2, details.size());
        assertEquals(new VillageDetailDTO(6677, "Advi Khanapur", "506001", null, null), details.get(0));
        assertEquals(new VillageDetailDTO(9625, "Alkur", null, null, null), details.get(1));
    }



    @Test
    void villageDetails_includeTuAndFacilityNames_withoutChangingVillageName() {
        stopTbUser(4, role("275140,8277", "Ambaguda,Akharasol"));
        villageRows(new Object[]{275140, "Ambaguda", "764001", "Boriguma", "Mathalput PHC"},
                new Object[]{8277, "Akharasol", null, "Raighar", "Clinic , Ortho , Spine"});

        UserServiceRoleDTO result = userService.getUserDetail(4);

        // villageName list is unchanged: no TU / facility text in it
        assertEquals("Ambaguda (275140),Akharasol (8277)", result.getVillageName());
        List<VillageDetailDTO> details = result.getVillageDetails();
        assertEquals(new VillageDetailDTO(275140, "Ambaguda", "764001", null, null, "Boriguma", "Mathalput PHC"),
                details.get(0));
        // commas inside a facility name are removed
        assertEquals("Clinic Ortho Spine", details.get(1).getFacilityName());
        assertEquals("Raighar", details.get(1).getTuName());
    }

    @Test
    void villageDetails_villageMissingFromMaster_returnedWithNulls() {
        stopTbUser(2, role("111,222", "One,Two"));
        villageRows(village(111, "One", "560001"));

        List<VillageDetailDTO> details = userService.getUserDetail(2).getVillageDetails();

        assertEquals(new VillageDetailDTO(111, "One", "560001", null, null), details.get(0));
        assertEquals(new VillageDetailDTO(222, "Two", null, null, null), details.get(1));
    }

    @Test
    void villageDetails_blankPinCode_becomesNull() {
        stopTbUser(3, role("5", "Five"));
        villageRows(village(5, "Five", "  "));

        VillageDetailDTO detail = userService.getUserDetail(3).getVillageDetails().get(0);

        assertNull(detail.getPinCode());
        assertNull(detail.getResidentialAreaId());
        assertNull(detail.getResidentialArea());
    }

    @Test
    void villageDetails_lookupFailure_doesNotFailLogin() {
        stopTbUser(4, role("7", "Seven"));
        when(userServiceRoleRepo.findNikshayVillageDetails(any())).thenThrow(new RuntimeException("db down"));

        UserServiceRoleDTO result = userService.getUserDetail(4);

        assertNull(result.getVillageDetails());
        assertEquals("7", result.getVillageId());
    }

    @Test
    void villageDetails_largeVillageList_isLookedUpInChunks() {
        String ids = IntStream.rangeClosed(1, 2500).mapToObj(String::valueOf).collect(Collectors.joining(","));
        String names = IntStream.rangeClosed(1, 2500).mapToObj(i -> "V" + i).collect(Collectors.joining(","));
        stopTbUser(5, role(ids, names));
        when(userServiceRoleRepo.findNikshayVillageDetails(any())).thenAnswer(inv -> {
            Collection<Integer> chunk = inv.getArgument(0);
            assertTrue(chunk.size() <= 1000);
            List<Object[]> rows = new ArrayList<>();
            for (Integer id : chunk) {
                rows.add(village(id, "V" + id, "50" + (1000 + id % 9000)));
            }
            return rows;
        });

        List<VillageDetailDTO> details = userService.getUserDetail(5).getVillageDetails();

        verify(userServiceRoleRepo, times(3)).findNikshayVillageDetails(any());
        assertEquals(2500, details.size());
        assertEquals(1, details.get(0).getVillageId());
        assertEquals(2500, details.get(2499).getVillageId());
        assertEquals("501501", details.get(500).getPinCode());
    }

    @Test
    void villageDetails_notSentForNonStopTbUser() {
        when(userServiceRoleRepo.getUserRole(6)).thenReturn(Collections.singletonList(role("1,2", "A,B")));
        when(userServiceRoleRepo.getNikshayMappingRows(6, PSM)).thenReturn(Collections.emptyList());

        UserServiceRoleDTO result = userService.getUserDetail(6);

        assertNull(result.getVillageDetails());
        verify(userServiceRoleRepo, never()).findNikshayVillageDetails(anyCollection());
    }
}
