package com.iemr.flw.dto.iemr;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.iemr.flw.domain.iemr.IncentiveDoc;
import lombok.Data;

import java.util.List;

@Data
public  class PaymentItem {
        @JsonProperty("activity_code")
        public String activityCode;

        @JsonProperty("count")
        public String count;

        @JsonProperty("incentive_amount")
        public String incentiveAmount;

        @JsonProperty("incentiveDoc")
        public List<IncentiveDoc> incentiveDocs;


    }