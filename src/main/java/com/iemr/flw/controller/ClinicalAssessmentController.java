package com.iemr.flw.controller;

import com.iemr.flw.service.ClinicalAssessmentCaseService;
import com.iemr.flw.utils.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/clinicalAssessment")
public class ClinicalAssessmentController {

    private final Logger logger = LoggerFactory.getLogger(ClinicalAssessmentController.class);

    private final ClinicalAssessmentCaseService clinicalAssessmentCaseService;

    public ClinicalAssessmentController(ClinicalAssessmentCaseService clinicalAssessmentCaseService) {
        this.clinicalAssessmentCaseService = clinicalAssessmentCaseService;
    }

    @GetMapping("/getAssessedCases")
    @Operation(summary = "Beneficiary IDs of this camp's Clinical Specialist cases that the doctor has assessed "
            + "(newest first, each once). All filters are optional.")
    public ResponseEntity<ApiResponse> getAssessedCases(
            @RequestParam(required = false) Integer vanId,
            @RequestParam(required = false) Integer providerServiceMapId,
            @RequestParam(required = false) Integer villageId,
            @RequestParam(required = false) Long beneficiaryId) {
        try {
            List<Long> beneficiaryIds = clinicalAssessmentCaseService.getAssessedCases(vanId, providerServiceMapId,
                    villageId, beneficiaryId);
            return ResponseEntity.ok(new ApiResponse(true, "Assessed cases fetched successfully", beneficiaryIds));
        } catch (Exception e) {
            logger.error("Error in getAssessedCases: {}", e.getMessage(), e);
            return ResponseEntity.internalServerError()
                    .body(new ApiResponse(false, "Error fetching assessed cases: " + e.getMessage(), null));
        }
    }
}
