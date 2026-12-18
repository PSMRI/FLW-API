package com.iemr.flw.dto.iemr;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One assigned village's master Pincode in getUserDetail (Stop TB only); null where the village master
 * has none. residentialAreaId / residentialArea are always null for now (no village-level source yet)
 * and are kept so the response shape matches the app. tuName / facilityName are display-only labels.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VillageDetailDTO {
    private Integer villageId;

    private String villageName;

    private String pinCode;

    private Integer residentialAreaId;

    private String residentialArea;

    // TU and facility the village belongs to, for display next to the village in the app. Never saved.
    private String tuName;

    private String facilityName;

    public VillageDetailDTO(Integer villageId, String villageName, String pinCode,
                            Integer residentialAreaId, String residentialArea) {
        this(villageId, villageName, pinCode, residentialAreaId, residentialArea, null, null);
    }
}
