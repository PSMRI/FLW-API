package com.iemr.flw.service;

import com.iemr.flw.dto.identity.GetBenRequestHandler;
import com.iemr.flw.dto.iemr.IncentiveActivityDTO;
import com.iemr.flw.dto.iemr.IncentiveRequestDTO;
import com.iemr.flw.dto.iemr.PendingActivityDTO;

import java.util.List;

public interface IncentiveService {

    String saveIncentivesMaster(List<IncentiveActivityDTO> activityDTOS);

    String getIncentiveMaster(IncentiveRequestDTO incentiveRequestDTO);

    String getAllIncentivesByUserId(GetBenRequestHandler requestDTO);
    String getAllIncentivesGroupedSummary(GetBenRequestHandler requestDTO,Integer userId);
    String getAllIncentivesGroupedActivity(GetBenRequestHandler requestDTO);

    /** Same list, filtered for the logged-in reviewer (callerId from the JWT; null keeps the plain list). */
    default String getAllIncentivesGroupedActivity(GetBenRequestHandler requestDTO, Integer callerId) {
        return getAllIncentivesGroupedActivity(requestDTO);
    }

    String updateIncentive(PendingActivityDTO pendingActivityDTO);
    public String updateClaimStatus(Integer ashaId,
                                    Integer month,
                                    Integer year,
                                    Boolean isClaimed,
                                    String token,String incentiveId);}
