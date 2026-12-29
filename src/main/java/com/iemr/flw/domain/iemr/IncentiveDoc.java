package com.iemr.flw.domain.iemr;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One supporting document of a payment item: the beneficiary and the image / file. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class IncentiveDoc {
    @JsonProperty("ben_id")
    public String benId;

    @JsonProperty("ben_name")
    public String benName;

    /** As stored on the form: Base64 image or file path. */
    @JsonProperty("doc")
    public String doc;
}
