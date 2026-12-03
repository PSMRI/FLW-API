package com.iemr.flw.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** One page of pending retests, with the totals the app needs to page through them. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RetestListResponseDto {
    /** Page this is (offset / limit), starting at 0. */
    private int pageNo;
    private int limit;
    private long offset;
    private long totalCount;
    private int totalPages;
    private List<PendingRetestDto> retests;
}
