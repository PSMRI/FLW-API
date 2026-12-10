package com.iemr.flw.masterEnum;

/**
 * Providers stamped on diagnostic orders (tb_diagnostic_order.provider_code). EMRLITE is the ProRad vendor
 * integration. diagnostic.provider.xray / .truenat name the vendor used for new orders while Camp Setup has
 * the device on INTEGRATED (see CampDeviceConfigService).
 *
 * GOVERNMENT is not a vendor: it is the provider stamped on an order created while Camp Setup had its device on
 * MANUAL (a government device, results entered by hand). It is never pushed, polled or cancelled; see
 * DiagnosticProviderFactory.isVendor. Orders created before it existed have no provider, which means the same.
 */
public enum DiagnosticProviderCode {
    EMRLITE,
    GOVERNMENT
}