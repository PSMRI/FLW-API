package com.iemr.flw.service.impl;

import com.iemr.flw.dto.iemr.UserServiceRoleDTO;
import com.iemr.flw.repo.iemr.UserServiceRoleRepo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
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
    private void stopTbUser(int userId, Object[] nikshayRow) {
        when(userServiceRoleRepo.getUserRole(userId)).thenReturn(Collections.singletonList(role("1", "A")));
        List<Object[]> nikshayRows = new ArrayList<>();
        nikshayRows.add(nikshayRow);
        when(userServiceRoleRepo.getNikshayMappingRows(userId, PSM)).thenReturn(nikshayRows);
        when(userServiceRoleRepo.findNikshayTuNames(any())).thenReturn(Collections.emptyList());
        when(userServiceRoleRepo.findNikshayFacilityNames(any())).thenReturn(Collections.emptyList());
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
        stopTbUser(7, new Object[]{"10", "20,21,22", null, null});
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
        stopTbUser(8, new Object[]{"10", "20", null, 428});
        when(userServiceRoleRepo.findVanName(428)).thenReturn("KA Van M1");

        UserServiceRoleDTO result = userService.getUserDetail(8);

        assertEquals(428, result.getTeamId());
        assertEquals("KA Van M1", result.getTeamName());
    }

    @Test
    void teamName_notSentWhenNoTeamIsMapped() {
        stopTbUser(9, new Object[]{"10", "20", null, null});

        UserServiceRoleDTO result = userService.getUserDetail(9);

        assertNull(result.getTeamId());
        assertNull(result.getTeamName());
        verify(userServiceRoleRepo, never()).findVanName(any());
    }
}
