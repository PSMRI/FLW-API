package com.iemr.flw.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/** Body of POST /diagnostic/retest/getRetestList. */
@Data
@NoArgsConstructor
public class RetestListRequestDto {
    /** Camp van whose retests to list. Optional, but at least one of vanId, providerServiceMapId or villageId is required. */
    private Integer vanId;
    /** Records per page. Defaults to 20, at most 100. */
    private Integer limit;
    /** Page to return, starting at 0. Defaults to 0. Used only when offset is not sent. */
    private Integer pageNo;
    /** Records to skip. When not sent it is pageNo * limit. */
    private Integer offset;
    /** Optional filters. */
    private Integer providerServiceMapId;
    private Integer villageId;
}
