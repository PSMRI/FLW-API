package com.iemr.flw.integration.provider;

import com.iemr.flw.masterEnum.DiagnosticProviderCode;

import com.iemr.flw.masterEnum.DiagnosticOrderType;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import com.iemr.flw.service.CampDeviceConfigService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
public class DiagnosticProviderFactory {

    @Autowired
    private CampDeviceConfigService campDeviceConfigService;

    @Autowired
    private List<DiagnosticProvider> providers;

    private Map<String, DiagnosticProvider> registry;

    @PostConstruct
    public void init() {
        registry = providers.stream()
                .collect(Collectors.toMap(DiagnosticProvider::getProviderCode, p -> p));
    }

    // Whether this order provider is a vendor integration (pushed, polled, cancelled): set and not GOVERNMENT.
    // GOVERNMENT, and no provider on orders created before it existed, mean a manual (government device) order.
    public static boolean isVendor(String providerCode) {
        return providerCode != null && !providerCode.isBlank()
                && !DiagnosticProviderCode.GOVERNMENT.name().equalsIgnoreCase(providerCode.trim());
    }

    public DiagnosticProvider getProvider(String providerCode) {
        DiagnosticProvider provider = registry.get(providerCode);
        if (provider == null) {
            throw new IllegalArgumentException("No diagnostic provider registered for code: " + providerCode);
        }
        return provider;
    }

    // Provider for a NEW order: XRAY_CHEST and the TrueNat family (MTB/MTB_PLUS) each follow the camp's
    // Camp Setup mode (Redis): the env vendor (diagnostic.provider.*) when the device is INTEGRATED, GOVERNMENT
    // when MANUAL or on central.
    // Check with isVendor.
    // An existing order is always handled with its own providerCode.
    public String getProviderCodeForOrderType(DiagnosticOrderType orderType) {
        return campDeviceConfigService.providerCodeFor(orderType);
    }

    public DiagnosticProvider getProviderForOrderType(DiagnosticOrderType orderType) {
        return getProvider(getProviderCodeForOrderType(orderType));
    }
}
