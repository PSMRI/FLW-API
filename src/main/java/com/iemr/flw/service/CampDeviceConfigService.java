package com.iemr.flw.service;

import com.iemr.flw.domain.iemr.User;
import com.iemr.flw.masterEnum.CampDeviceMode;
import com.iemr.flw.masterEnum.DiagnosticProviderCode;
import com.iemr.flw.masterEnum.DiagnosticOrderType;
import com.iemr.flw.repo.iemr.EmployeeMasterRepo;
import com.iemr.flw.utils.JwtUtil;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * This camp hub's device modes, X-ray and TrueNat each on its own, set from the app's Camp Setup and shared
 * by all tablets.
 *
 * Each device's mode is a plain Redis string with no expiry: flw:camp:device-config:{vanID}:xray and
 * ...:truenat, value INTEGRATED or MANUAL. It survives an app restart without a DB table: it's a daily
 * operational setting, not program data, and is never synced to central. Who changed it and when is only
 * logged, not stored. Each value is cached here once read, so a later Redis outage doesn't change the
 * running mode.
 *
 * A device with nothing in Redis (checked at startup, and again whenever its key is found missing) gets the
 * camp state's default written there: the van's state name (m_van.StateID -> m_state.StateName) in that
 * device's government list (diagnostic.government.xray.states / .truenat.states, e.g. "Rajasthan, Odisha",
 * case ignored) -> MANUAL (government device, results entered by hand); otherwise INTEGRATED (ProRad),
 * including a van that has no state. The default is only written after the van's m_van row was read: if that
 * lookup fails (DB error, van not found), nothing is saved, and the next read retries, so a recovered DB
 * still gives a government camp its MANUAL default. Until then the default applies without being saved.
 * The mode picks the provider for NEW orders: INTEGRATED -> the vendor in diagnostic.provider.xray / .truenat
 * (e.g. EMRLITE), MANUAL -> GOVERNMENT. On central (no van) it is always GOVERNMENT: orders are never pushed to the vendor from central. An existing order
 * keeps its own provider.
 *
 * The modes in effect are also logged at most once an hour, when something reads them (new orders, the
 * Camp Setup GET): no scheduler, so nothing is logged while the hub is idle.
 */
@Service
public class CampDeviceConfigService {

    private static final Logger logger = LoggerFactory.getLogger(CampDeviceConfigService.class);

    private static final String KEY_PREFIX = "flw:camp:device-config:";
    private static final long STATUS_LOG_INTERVAL_MS = 60L * 60 * 1000;

    // Where a device's mode in effect comes from (returned as "source").
    private static final String SOURCE_SAVED = "SAVED";                 // Camp Setup saved in Redis
    private static final String SOURCE_STATE_DEFAULT = "STATE_DEFAULT"; // camp's state vs government states

    /** The two device families Camp Setup configures. */
    private enum Device {
        XRAY("xray", "X-ray"),
        TRUENAT("truenat", "TrueNat");

        final String key;
        final String label;

        Device(String key, String label) {
            this.key = key;
            this.label = label;
        }

        static Device of(DiagnosticOrderType orderType) {
            return DiagnosticOrderType.XRAY_CHEST.equals(orderType) ? XRAY : TRUENAT;
        }
    }

    /** A device's mode in effect and where it comes from. */
    private record DeviceMode(String mode, String source) {
    }

    // The vendor a device uses while it is INTEGRATED; blank = no vendor on this hub (INTEGRATED can't be saved).
    @Value("${diagnostic.provider.xray:}")
    private String xrayProviderCode;

    @Value("${diagnostic.provider.truenat:}")
    private String truenatProviderCode;

    // Names of the states (comma-separated, as in m_state.StateName, e.g. "Rajasthan, Odisha, Punjab") whose
    // camps run a government X-ray / TrueNat device. Blank = none. Each device has its own list.
    @Value("${diagnostic.government.xray.states:}")
    private String governmentXrayStatesProperty;

    @Value("${diagnostic.government.truenat.states:}")
    private String governmentTruenatStatesProperty;

    // Spring Boot's auto-configured String template: the shared redisTemplate bean serializes values as User.
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private CampConfigService campConfigService;

    @Autowired
    private EmployeeMasterRepo employeeMasterRepo;

    @Autowired
    private JwtUtil jwtUtil;

    // State names as configured (for the API and logs).
    private List<String> governmentXrayStates = Collections.emptyList();
    private List<String> governmentTruenatStates = Collections.emptyList();

    // Each device's saved mode, cached once read: empty = nothing saved; null = not read yet (or the last
    // read failed, so it is retried).
    private volatile Optional<String> cachedXray;
    private volatile Optional<String> cachedTruenat;

    // When the modes in effect were last logged (0 = never, so the first read logs them).
    private final AtomicLong lastStatusLogMs = new AtomicLong();

    @PostConstruct
    void parseGovernmentStates() {
        governmentXrayStates = parseStates(governmentXrayStatesProperty);
        governmentTruenatStates = parseStates(governmentTruenatStatesProperty);
        logger.info("Government-device states: X-ray {}, TrueNat {}", governmentXrayStates, governmentTruenatStates);
    }

    /** At startup, reads each device's mode, which writes the state default for a device with none saved. */
    @EventListener(ApplicationReadyEvent.class)
    public void seedFromCampState() {
        for (Device device : Device.values()) {
            saved(device);
        }
    }

    /**
     * Provider code for a new order of this type, by the Camp Setup mode in Redis: INTEGRATED -> the env vendor
     * (diagnostic.provider.xray / .truenat, e.g. EMRLITE), MANUAL -> GOVERNMENT (government device, results entered
     * by hand). The env vendor is only read when the mode is INTEGRATED. Central (no van): always GOVERNMENT.
     * INTEGRATED with no env vendor (e.g. the state default on a hub without one) also gives GOVERNMENT.
     */
    public String providerCodeFor(DiagnosticOrderType orderType) {
        if (!campConfigService.isCampConfigured()) return DiagnosticProviderCode.GOVERNMENT.name();
        logStatusIfDue();
        Device device = Device.of(orderType);
        if (!CampDeviceMode.INTEGRATED.name().equals(modeInEffect(device).mode())) {
            return DiagnosticProviderCode.GOVERNMENT.name();
        }
        String vendor = vendor(device);
        if (vendor == null) {
            logger.warn("{} is INTEGRATED but no vendor is configured (diagnostic.provider.{}): order is GOVERNMENT",
                    device.label, device.key);
            return DiagnosticProviderCode.GOVERNMENT.name();
        }
        return vendor;
    }

    /** GET /diagnostic/camp/config: each device's mode in effect, {xray: "MANUAL", truenat: "INTEGRATED"}. */
    public Map<String, String> describe() {
        logStatusIfDue();
        Map<String, String> out = new LinkedHashMap<>();
        for (Device device : Device.values()) {
            out.put(device.key, modeInEffect(device).mode());
        }
        return out;
    }

    /**
     * GET /diagnostic/camp/governmentStates: for each device, the states whose camps run a government device,
     * as configured: {xray: ["Rajasthan", "Odisha"], truenat: ["Punjab"]}.
     */
    public Map<String, List<String>> governmentStates() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Device device : Device.values()) {
            out.put(device.key, governmentStates(device));
        }
        return out;
    }

    /**
     * PUT /diagnostic/camp/config: saves the mode of each device sent (xrayMode and/or truenatMode) for all
     * tablets; a device not sent keeps its mode. Who changed what, and when, is logged.
     */
    public synchronized Map<String, String> save(String xrayMode, String truenatMode, String jwtToken) {
        String user = forLog(resolveUserName(jwtToken));
        logger.info("Camp Setup update requested at {} by {}: xrayMode={}, truenatMode={}",
                LocalDateTime.now(), user, forLog(xrayMode), forLog(truenatMode));
        try {
            if (!campConfigService.isCampConfigured()) {
                throw new IllegalStateException("Camp Setup can only be saved on a camp hub (stoptb.van.id is not set)");
            }
            Map<Device, CampDeviceMode> requested = new LinkedHashMap<>();
            if (blankToNull(xrayMode) != null) requested.put(Device.XRAY, parseMode("xrayMode", xrayMode));
            if (blankToNull(truenatMode) != null) requested.put(Device.TRUENAT, parseMode("truenatMode", truenatMode));
            if (requested.isEmpty()) {
                throw new IllegalArgumentException("Send xrayMode and/or truenatMode (INTEGRATED or MANUAL)");
            }
            for (Map.Entry<Device, CampDeviceMode> e : requested.entrySet()) {
                if (e.getValue() == CampDeviceMode.INTEGRATED && vendor(e.getKey()) == null) {
                    throw new IllegalArgumentException("No " + e.getKey().label + " vendor is configured on this hub "
                            + "(diagnostic.provider." + e.getKey().key + "); " + e.getKey().label + " can only be MANUAL");
                }
            }

            Map<Device, DeviceMode> before = new LinkedHashMap<>();
            Map<String, String> writes = new LinkedHashMap<>();
            for (Map.Entry<Device, CampDeviceMode> e : requested.entrySet()) {
                before.put(e.getKey(), modeInEffect(e.getKey()));
                writes.put(key(e.getKey()), e.getValue().name());
            }
            // Both devices in one write. Redis unreachable: the exception reaches the app (500) and the
            // running modes are left as they were.
            stringRedisTemplate.opsForValue().multiSet(writes);
            LocalDateTime now = LocalDateTime.now();
            for (Map.Entry<Device, CampDeviceMode> e : requested.entrySet()) {
                Device device = e.getKey();
                setCached(device, Optional.of(e.getValue().name()));
                DeviceMode was = before.get(device);
                logger.info("Camp Setup {} updated at {} by {} (vanID={}): {} -> {} (previous from {})",
                        device.label, now, user, campConfigService.getVanID(), was.mode(), e.getValue(), was.source());
            }
            return describe();
        } catch (RuntimeException e) {
            logger.warn("Camp Setup update by {} rejected: {}", user, forLog(e.getMessage()));
            throw e;
        }
    }

    // The device's mode in Redis; else the camp's state default.
    private DeviceMode modeInEffect(Device device) {
        Optional<String> saved = saved(device);
        if (saved.isPresent()) return new DeviceMode(saved.get(), SOURCE_SAVED);
        return new DeviceMode(stateDefaultMode(device, campStateName()), SOURCE_STATE_DEFAULT);
    }

    // State name in this device's government list -> MANUAL; otherwise (incl. no van state, e.g. central)
    // INTEGRATED. The vendor is not consulted here.
    private String stateDefaultMode(Device device, String stateName) {
        return (isGovernmentState(device, stateName) ? CampDeviceMode.MANUAL : CampDeviceMode.INTEGRATED).name();
    }

    private Optional<String> saved(Device device) {
        Optional<String> c = cached(device);
        return c != null ? c : loadSaved(device);
    }

    // Reads the mode from Redis (writing the state default when there is none) and caches it. Synchronized like
    // save(), so a read that began before a save can't put its older value in the cache after the save has
    // published the new one: the cache is checked again once the lock is held.
    private synchronized Optional<String> loadSaved(Device device) {
        Optional<String> c = cached(device);
        if (c != null) return c;
        // Central (no van) has no Camp Setup: the state default (INTEGRATED) applies there.
        if (!campConfigService.isCampConfigured()) {
            setCached(device, Optional.empty());
            return Optional.empty();
        }
        try {
            String value = stringRedisTemplate.opsForValue().get(key(device));
            String mode = value == null ? null : value.trim().toUpperCase(Locale.ROOT);
            if (mode != null && !isMode(mode)) {
                logger.warn("Ignoring malformed Camp Setup in Redis ({}): '{}'", key(device), forLog(value));
                mode = null;
            }
            if (mode == null) {
                // Not cached when the default could not be written, so the next call tries again.
                return seedStateDefault(device);
            }
            c = Optional.of(mode);
            setCached(device, c);
            return c;
        } catch (Exception e) {
            // Not cached, so the next call retries Redis.
            logger.warn("Could not read {} Camp Setup from Redis ({}): using the camp state's default for now: {}",
                    device.label, key(device), e.getMessage());
            return Optional.empty();
        }
    }

    // No mode in Redis: write the camp state's default (setIfAbsent, so a mode a tablet saved meanwhile is kept)
    // and cache what Redis then holds. Only after the van's m_van row was read: a failed lookup also gives a
    // null state, and saving INTEGRATED from it would outlive the DB's recovery for a government camp.
    private Optional<String> seedStateDefault(Device device) {
        if (!campConfigService.isVanRead()) {
            logger.warn("No {} Camp Setup in Redis ({}) and the camp's van could not be read from m_van: not saving"
                    + " a default; the state default applies unsaved and is retried on the next read",
                    device.label, key(device));
            return Optional.empty();
        }
        String stateName = campStateName();
        String mode = stateDefaultMode(device, stateName);
        Boolean written = stringRedisTemplate.opsForValue().setIfAbsent(key(device), mode);
        String stored = stringRedisTemplate.opsForValue().get(key(device));
        String storedMode = stored == null ? null : stored.trim().toUpperCase(Locale.ROOT);
        if (storedMode == null || !isMode(storedMode)) {
            // A malformed value already in the key (setIfAbsent can't replace it): the state default applies,
            // cached as unsaved so Redis isn't re-read on every call; the next Camp Setup save overwrites it.
            setCached(device, Optional.empty());
            return Optional.empty();
        }
        logger.info("Camp Setup {} not in Redis (vanID={}, state={}): {}", device.label,
                campConfigService.getVanID(), stateName, Boolean.TRUE.equals(written)
                        ? "set to the state default " + mode : "already saved meanwhile as " + storedMode);
        Optional<String> c = Optional.of(storedMode);
        setCached(device, c);
        return c;
    }

    private Optional<String> cached(Device device) {
        return device == Device.XRAY ? cachedXray : cachedTruenat;
    }

    private void setCached(Device device, Optional<String> value) {
        if (device == Device.XRAY) cachedXray = value;
        else cachedTruenat = value;
    }

    // At most once an hour, on a read of the modes (no scheduler: nothing is logged while nothing reads them).
    private void logStatusIfDue() {
        long now = System.currentTimeMillis();
        long last = lastStatusLogMs.get();
        if (now - last < STATUS_LOG_INTERVAL_MS || !lastStatusLogMs.compareAndSet(last, now)) return;
        try {
            DeviceMode xray = modeInEffect(Device.XRAY);
            DeviceMode truenat = modeInEffect(Device.TRUENAT);
            logger.info("Camp Setup in effect (vanID={}, state={}): X-ray {} ({}), TrueNat {} ({})",
                    campConfigService.isCampConfigured() ? campConfigService.getVanID() : null, campStateName(),
                    xray.mode(), xray.source(), truenat.mode(), truenat.source());
        } catch (Exception e) {
            logger.warn("Could not log the Camp Setup in effect: {}", e.getMessage());
        }
    }

    private List<String> governmentStates(Device device) {
        return device == Device.XRAY ? governmentXrayStates : governmentTruenatStates;
    }

    // Case and surrounding spaces ignored, so "odisha" in the env matches m_state's "Odisha".
    private boolean isGovernmentState(Device device, String stateName) {
        if (stateName == null) return false;
        String name = normalizeState(stateName);
        return governmentStates(device).stream().anyMatch(s -> s.equalsIgnoreCase(name));
    }

    // The env vendor for a device: null when blank, a CI placeholder ("@env.X@") left unresolved, or GOVERNMENT
    // (not a vendor).
    private String vendor(Device device) {
        String code = blankToNull(device == Device.XRAY ? xrayProviderCode : truenatProviderCode);
        if (code == null || (code.startsWith("@") && code.endsWith("@"))) return null;
        code = code.trim().toUpperCase();
        return DiagnosticProviderCode.GOVERNMENT.name().equals(code) ? null : code;
    }

    private String campStateName() {
        return campConfigService.isCampConfigured() ? campConfigService.getStateName() : null;
    }

    private String key(Device device) {
        return KEY_PREFIX + campConfigService.getVanID() + ":" + device.key;
    }

    private static List<String> parseStates(String value) {
        List<String> names = new ArrayList<>();
        if (value != null) {
            for (String part : value.split(",")) {
                String name = normalizeState(part);
                if (!name.isEmpty() && names.stream().noneMatch(n -> n.equalsIgnoreCase(name))) names.add(name);
            }
        }
        return Collections.unmodifiableList(names);
    }

    // Trimmed, inner runs of spaces collapsed: compared with equalsIgnoreCase, so "  andhra   PRADESH "
    // matches "Andhra Pradesh".
    private static String normalizeState(String name) {
        return name.trim().replaceAll("\\s+", " ");
    }

    private static boolean isMode(String value) {
        return CampDeviceMode.INTEGRATED.name().equals(value) || CampDeviceMode.MANUAL.name().equals(value);
    }

    private static CampDeviceMode parseMode(String field, String value) {
        try {
            return CampDeviceMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(field + " must be INTEGRATED or MANUAL, got '" + value + "'");
        }
    }

    // Same as the diagnostic order service: m_user's username, else the token's.
    private String resolveUserName(String jwtToken) {
        try {
            User user = employeeMasterRepo.findUserByUserID(jwtUtil.extractUserId(jwtToken));
            if (user != null && user.getUserName() != null && !user.getUserName().isBlank()) {
                return user.getUserName();
            }
        } catch (Exception e) {
            logger.warn("Could not resolve Camp Setup user's username from m_user: {}", e.getMessage());
        }
        try {
            return jwtUtil.extractUsername(jwtToken);
        } catch (Exception e) {
            return "unknown";
        }
    }

    // A request or stored value made safe to log (log injection): line breaks and other control characters
    // become '_', so a value can't start a forged log line, and it is cut to 100 characters.
    private static String forLog(String value) {
        if (value == null) return "null";
        String clean = value.replaceAll("[\\r\\n\\t\\p{Cntrl}]", "_");
        return clean.length() > 100 ? clean.substring(0, 100) + "..." : clean;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
