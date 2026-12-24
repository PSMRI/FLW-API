package com.iemr.flw.dto.iemr;

import lombok.Data;
import lombok.Getter;
import lombok.Setter;

import java.util.List;
import java.util.Map;

@Data
@Getter
@Setter
public class UserServiceRoleDTO {
    private Integer userId;
    private String name;
    private String userName;
    private Integer stateId;
    private String stateName;
    private Integer workingDistrictId;
    private String workingDistrictName;
    private Short serviceProviderId;
    private Integer roleId;
    private String roleName;
    private Integer providerServiceMapId;
    private Integer blockId;
    private String blockName;
    private String villageId;
    private String villageName;
    private Map<String, Object> facilityData;
    private Map<String,Object> gamification;

    // Stop TB / Nikshay location scope — populated only when serviceName = "Stop TB".
    // Set via setters after construction (additive, not part of the base constructor
    // so every other service line's DTO construction stays exactly as it is today).
    private String tuId;
    private String tuName;
    private String healthFacilityId;
    private String healthFacilityName;

    // AMM-2548 — codes, in the same order as tuId / healthFacilityId (comma-separated, "" when blank).
    private String tuCode;

    private String healthFacilityNikshayCode;

    private String healthFacilityCode;

    // AMM-2548 — the user's Stop TB team (an MMU van, mapped in Admin work location mapping). Null when no team.
    private Integer teamId;

    private String teamName;

    // Stop TB only: Pincode of each assigned village, in villageId order.
    // villageId / villageName above stay as they are for older app builds.
    private List<VillageDetailDTO> villageDetails;

    public UserServiceRoleDTO(Integer userId, String name, String userName, Integer stateId, String stateName, Integer workingDistrictId, String workingDistrictName, Short serviceProviderId, Integer roleId, String roleName, Integer providerServiceMapId, Integer blockId, String blockName, String villageId, String villageName) {
        this.userId = userId;
        this.name = name;
        this.userName = userName;
        this.stateId = stateId;
        this.stateName = stateName;
        this.workingDistrictId = workingDistrictId;
        this.workingDistrictName = workingDistrictName;
        this.serviceProviderId = serviceProviderId;
        this.roleId = roleId;
        this.roleName = roleName;
        this.providerServiceMapId = providerServiceMapId;
        this.blockId = blockId;
        this.blockName = blockName;
        this.villageId = villageId;
        this.villageName = villageName;
    }

    public UserServiceRoleDTO() {

    }
}
