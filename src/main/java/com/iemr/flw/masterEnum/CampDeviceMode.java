package com.iemr.flw.masterEnum;

/** How a camp runs a diagnostic device family (X-ray, TrueNat), chosen in the app's Camp Setup. */
public enum CampDeviceMode {
    /** ProRad device integrated with the hub: orders are pushed to the vendor and polled for results. */
    INTEGRATED,
    /** Government device: no vendor, results are entered by hand (orders start as MANUAL_ENTRY). */
    MANUAL
}
