package com.iemr.flw.dto.iemr;

import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Data
public class PendingActivityDTO {
    /** incentive_activity_record.id of the incentive the documents belong to. */
    private Long id;
    /** Same as id (either may be sent). */
    private Long incentiveRecordId;
    private Integer userId;
    private List<MultipartFile> images;
    private String moduleName;
    private String activityName;
}
