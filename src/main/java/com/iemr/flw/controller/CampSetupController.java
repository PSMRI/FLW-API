package com.iemr.flw.controller;

import com.iemr.flw.service.CampDeviceConfigService;
import com.iemr.flw.utils.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

// The app's Camp Setup: this hub's X-ray / TrueNat device modes, shared by every tablet of the camp.
// Invalid input -> 400, saving on a server that isn't a camp hub -> 409 (GlobalExceptionHandler).
@RestController
@RequestMapping("/diagnostic/camp")
public class CampSetupController {

    private final CampDeviceConfigService campDeviceConfigService;

    public CampSetupController(CampDeviceConfigService campDeviceConfigService) {
        this.campDeviceConfigService = campDeviceConfigService;
    }

    @GetMapping("/config")
    @Operation(summary = "Get this camp hub's device modes: {xray, truenat}, each INTEGRATED or MANUAL")
    public ResponseEntity<ApiResponse> getConfig() {
        return ResponseEntity.ok(new ApiResponse(true, "Camp setup fetched successfully",
                campDeviceConfigService.describe()));
    }

    @GetMapping("/governmentStates")
    @Operation(summary = "States whose camps run a government X-ray / TrueNat device "
            + "(diagnostic.government.xray.states / .truenat.states): {xray: [\"Rajasthan\", ...], "
            + "truenat: [...]}. In a listed state that device defaults to MANUAL until a Camp Setup is saved.")
    public ResponseEntity<ApiResponse> getGovernmentStates() {
        return ResponseEntity.ok(new ApiResponse(true, "Government states fetched successfully",
                campDeviceConfigService.governmentStates()));
    }

    @PutMapping("/config")
    @Operation(summary = "Save this camp hub's device modes for all tablets. Body: {xrayMode, truenatMode}, each "
            + "INTEGRATED or MANUAL; send either or both (a device not sent keeps its mode). Applies to new "
            + "orders only; existing orders keep their provider.")
    public ResponseEntity<ApiResponse> saveConfig(@RequestBody Map<String, String> body,
                                                  @RequestHeader("JwtToken") String jwtToken) {
        Map<String, String> saved = campDeviceConfigService.save(body.get("xrayMode"), body.get("truenatMode"), jwtToken);
        return ResponseEntity.ok(new ApiResponse(true, "Camp setup saved successfully", saved));
    }
}
