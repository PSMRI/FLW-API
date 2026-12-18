package com.iemr.flw.service.impl;

import com.iemr.flw.config.DiagnosticPollSettings;
import com.iemr.flw.domain.iemr.BenVisitDetail;
import com.iemr.flw.domain.iemr.DiagnosticOrder;
import com.iemr.flw.domain.iemr.DiagnosticResult;
import com.iemr.flw.domain.iemr.TBSuspected;
import com.iemr.flw.domain.iemr.User;
import com.iemr.flw.dto.DiagnosticOrderRequestDto;
import com.iemr.flw.dto.DiagnosticOrderResultDto;
import com.iemr.flw.dto.DiagnosticResultItemDto;
import com.iemr.flw.dto.DiagnosticOrderStatusSummaryDto;
import com.iemr.flw.dto.ManualDiagnosticResultRequestDto;
import com.iemr.flw.dto.VendorHealthDto;
import com.iemr.flw.integration.provider.DiagnosticCancelResult;
import com.iemr.flw.integration.provider.DiagnosticDocumentAsset;
import com.iemr.flw.integration.provider.DiagnosticPollResult;
import com.iemr.flw.integration.provider.TrueNatResultRules;
import com.iemr.flw.integration.provider.DiagnosticProvider;
import com.iemr.flw.integration.provider.DiagnosticProviderFactory;
import com.iemr.flw.integration.provider.DiagnosticPushResult;
import com.iemr.flw.masterEnum.DiagnosticOrderStatus;
import com.iemr.flw.masterEnum.DiagnosticCloseStage;
import com.iemr.flw.masterEnum.DiagnosticResultType;
import com.iemr.flw.masterEnum.DiagnosticOrderType;
import com.iemr.flw.repo.identity.BeneficiaryRepo;
import com.iemr.flw.repo.iemr.DiagnosticDocumentRepo;
import com.iemr.flw.repo.iemr.DiagnosticOrderRepo;
import com.iemr.flw.repo.iemr.DiagnosticResultRepo;
import com.iemr.flw.repo.iemr.EmployeeMasterRepo;
import com.iemr.flw.repo.iemr.TBSuspectedRepo;
import com.iemr.flw.service.CampConfigService;
import com.iemr.flw.service.DiagnosticDocumentService;
import com.iemr.flw.service.DiagnosticOrderService;
import com.iemr.flw.service.RetestRequestService;
import com.iemr.flw.service.TBStopVisitService;
import com.iemr.flw.utils.JwtUtil;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class DiagnosticOrderServiceImpl implements DiagnosticOrderService {

    private static final Logger logger = LoggerFactory.getLogger(DiagnosticOrderServiceImpl.class);

    private static final Set<String> BLOCKING_STATUSES = Set.of(
            DiagnosticOrderStatus.PENDING.name(),
            DiagnosticOrderStatus.COMPLETED.name(),
            DiagnosticOrderStatus.MANUAL_ENTRY.name(),
            DiagnosticOrderStatus.INVALID.name());

    // Statuses of an earlier visit's order that stop /order/push from creating a new order (the existing
    // one is returned instead). COMPLETED and FAILED do not block: a finished or failed test can be
    // ordered again, e.g. a retest the Clinical Specialist asked for. BLOCKING_STATUSES (above) still
    // guards the automatic orders: the retest after an invalid result and the MTB order after a TB
    // Presumptive X-ray.
    private static final Set<String> PUSH_BLOCKING_STATUSES = Set.of(
            DiagnosticOrderStatus.PENDING.name(),
            DiagnosticOrderStatus.MANUAL_ENTRY.name(),
            DiagnosticOrderStatus.INVALID.name());

    private static final Set<String> NON_REUSABLE_ON_CLOSE_STATUSES = Set.of(
            DiagnosticOrderStatus.COMPLETED.name(),
            DiagnosticOrderStatus.FAILED.name(),
            DiagnosticOrderStatus.CLOSED.name());

    // Statuses the scheduler polls and the daily cutoff expires — matches findXrayDueForPoll /
    // findTrueNatDueForPoll / findAllOutstandingOrders. INVALID (TrueNat only) is still polled: the
    // machine retests the same order itself and the retest result arrives on it later.
    private static final Set<String> OUTSTANDING_STATUSES = Set.of(
            DiagnosticOrderStatus.PENDING.name(),
            DiagnosticOrderStatus.IN_PROGRESS.name(),
            DiagnosticOrderStatus.INVALID.name());

    // Invalid test outcomes: the result is still recorded (result row, tb_suspected write-back, documents)
    // but the order is CLOSED instead of COMPLETED, so a retest can be pushed. The vendor reports an
    // invalid MTB run as "Error-2"; a manual entry uses "Invalid/Error".
    // Any X-ray summary starting with this (e.g. "AI Invalid Result"), case ignored, is an invalid X-ray.
    private static final String XRAY_INVALID_PREFIX = "AI Invalid";
    private static final String XRAY_TB_PRESUMPTIVE = "TB Presumptive";
    private static final String SPUTUM_INVALID_POLLED_RESULT = "Error-2";
    private static final String SPUTUM_INVALID_MANUAL_RESULT = "Invalid/Error";

    // Device IDs recorded on result rows (tb_diagnostic_result.device_id), picked by the order's own mode (see
    // mainDeviceId / rifDeviceId). Blank = not configured (left null). ProRad TrueNat results carry the
    // vendor's TruelabId instead.
    @Value("${diagnostic.xray.device-id:}")
    private String xrayDeviceId;            // ProRad (INTEGRATED) X-ray

    @Value("${diagnostic.govt.xray.device-id:}")
    private String govtXrayDeviceId;        // government (MANUAL) X-ray

    @Value("${diagnostic.govt.truenat.device-id:}")
    private String govtTruenatDeviceId;     // government (MANUAL) TrueNat, for MTB/MTB_PLUS and their RIF test

    @Autowired
    private DiagnosticOrderRepo diagnosticOrderRepo;

    @Autowired
    private DiagnosticResultRepo diagnosticResultRepo;

    @Autowired
    private TBSuspectedRepo tbSuspectedRepo;

    @Autowired
    private DiagnosticProviderFactory providerFactory;

    @Autowired
    private DiagnosticDocumentService diagnosticDocumentService;

    @Autowired
    private DiagnosticDocumentRepo diagnosticDocumentRepo;

    @Autowired
    private RetestRequestService retestRequestService;

    @Autowired
    private CampConfigService campConfigService;

    @Autowired
    private BeneficiaryRepo beneficiaryRepo;

    @Autowired
    private DiagnosticPollSettings diagnosticPollSettings;

    @Autowired
    private TBStopVisitService tbStopVisitService;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private EmployeeMasterRepo employeeMasterRepo;

    @Override
    public DiagnosticOrder createAndPushOrderByUser(DiagnosticOrderRequestDto request, String jwtToken) throws Exception {
        return createAndPushOrder(request, resolveActingUserName(jwtToken));
    }

    private String resolveActingUserName(String jwtToken) {
        try {
            User user = employeeMasterRepo.findUserByUserID(jwtUtil.extractUserId(jwtToken));
            if (user != null && user.getUserName() != null && !user.getUserName().isBlank()) {
                return user.getUserName();
            }
        } catch (Exception e) {
            logger.warn("Could not resolve acting user's username from m_user: {}", e.getMessage());
        }
        return jwtUtil.extractUsername(jwtToken);
    }

    @Override
    public DiagnosticOrder createAndPushOrderAsSystem(DiagnosticOrderRequestDto request) throws Exception {
        return createAndPushOrder(request, "SYSTEM");
    }

    // One lock per beneficiary, held across visit lookup → dedup check → insert → vendor push. Without it,
    // two simultaneous pushes for the same beneficiary could both pass the dedup check (or both create a
    // visit for today) and send the same patient to the vendor twice — shown as duplicate names on the
    // TrueNat machine. Keyed by beneficiary, not orderType, because the visit is shared across order types.
    // (release-3.9.3 keys its lock by beneficiary+orderType because there the client supplies the
    // visitCode; here the server creates the visit, so the key must be the beneficiary alone.)
    // In-memory, so it only serialises within this JVM: correct while orders are created only by the
    // single van server that can reach the vendor. Same mechanism as release-3.9.3: one ReentrantLock per
    // beneficiary, held weakly so an idle beneficiary's lock is garbage-collected — any thread waiting on
    // or holding it keeps a strong reference, so concurrent callers always share the same instance.
    // User requests wait at most LOCK_WAIT_SECONDS and then fail with a retry message, instead of piling
    // up behind a slow vendor push (bounded by the EmrLiteRestTemplateConfig timeouts).
    private final LoadingCache<Long, Lock> beneficiaryOrderLocks = CacheBuilder.newBuilder()
            .weakValues()
            .build(CacheLoader.from(beneficiaryId -> new ReentrantLock()));

    private static final long LOCK_WAIT_SECONDS = 30;

    private <T> T withBeneficiaryLock(Long beneficiaryId, Callable<T> action) throws Exception {
        Lock lock = beneficiaryLock(beneficiaryId);
        if (!lock.tryLock(LOCK_WAIT_SECONDS, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Another diagnostic order operation is still in progress for beneficiaryId="
                    + beneficiaryId + " — please retry shortly");
        }
        try {
            return action.call();
        } finally {
            lock.unlock();
        }
    }

    // For the poll scheduler: never waits. A busy beneficiary (user push/manual entry in progress) is
    // simply left for the next tick, rather than stalling the single scheduler thread behind it.
    private <T> Optional<T> withBeneficiaryLockIfFree(Long beneficiaryId, Callable<T> action) throws Exception {
        Lock lock = beneficiaryLock(beneficiaryId);
        if (!lock.tryLock()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(action.call());
        } finally {
            lock.unlock();
        }
    }

    private Lock beneficiaryLock(Long beneficiaryId) {
        if (beneficiaryId == null) {
            throw new IllegalArgumentException("beneficiaryId is required");
        }
        return beneficiaryOrderLocks.getUnchecked(beneficiaryId);
    }

    private DiagnosticOrder createAndPushOrder(DiagnosticOrderRequestDto request, String createdBy) throws Exception {
        return withBeneficiaryLock(request.getBeneficiaryId(), () -> createAndPushOrderLocked(request, createdBy));
    }

    private DiagnosticOrder createAndPushOrderLocked(DiagnosticOrderRequestDto request, String createdBy) throws Exception {
        return createAndPushOrderLocked(request, createdBy, false);
    }

    // automaticFollowUp: the order is created by the server as a consequence of another result (the MTB
    // order after a TB Presumptive X-ray), not asked for by a user. Such an order is never a repeat: an
    // order of this type the beneficiary already has, COMPLETED included, is returned instead (dedup as
    // before COMPLETED orders became re-orderable for Clinical Specialist retests).
    private DiagnosticOrder createAndPushOrderLocked(DiagnosticOrderRequestDto request, String createdBy,
                                                     boolean automaticFollowUp) throws Exception {
        Long beneficiaryId            = request.getBeneficiaryId();
        DiagnosticOrderType orderType = DiagnosticOrderType.fromCode(request.getOrderType());
        String orderEvent            = request.getOrderEvent();
        String patientFirstName      = request.getPatient().getFirstName();
        String patientLastName       = request.getPatient().getLastName();
        String patientDateOfBirth    = request.getPatient().getDateOfBirth();
        String patientSex            = request.getPatient().getSex();

        CloseReason close = resolveCloseReason(orderType, request.getReasonToCloseXray(),
                request.getReasonToCloseMTB(), request.getReasonToCloseRif());
        if (close != null) {
            if (close.stage() == DiagnosticCloseStage.RIF) {
                return closeRifStageLocked(beneficiaryId, orderType, close.reason(), createdBy);
            }
            return closeOrder(beneficiaryId, orderType, orderEvent, patientFirstName, patientLastName,
                    patientDateOfBirth, patientSex, close, createdBy);
        }

        Integer vanID = campConfigService.getVanID();
        Integer parkingPlaceID = campConfigService.getParkingPlaceID();

        Long beneficiaryRegID = beneficiaryRepo.getRegIDFromBenId(beneficiaryId);
        if (beneficiaryRegID == null) {
            throw new Exception("No beneficiaryRegID found for beneficiaryId=" + beneficiaryId);
        }
        BenVisitDetail visit = tbStopVisitService.getOrCreateVisitForToday(beneficiaryRegID, null, createdBy, vanID,
                parkingPlaceID);
        Long visitCode = visit.getVisitCode();

        String providerCode = providerFactory.getProviderCodeForOrderType(orderType);
        String externalOrderId = String.format("%s-%d-%s", UUID.randomUUID(), visitCode, orderType.name());

        Optional<DiagnosticOrder> latestForType = diagnosticOrderRepo
                .findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, orderType.name());

        Optional<DiagnosticOrder> existing = (latestForType.isPresent() && visitCode.equals(latestForType.get().getVisitCode()))
                ? latestForType
                : diagnosticOrderRepo.findFirstByBeneficiaryIdAndVisitCodeAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, visitCode, orderType.name());

        if (existing.isPresent()) {
            String existingStatus = existing.get().getStatus();
            boolean completed = DiagnosticOrderStatus.COMPLETED.name().equals(existingStatus);
            if (!DiagnosticOrderStatus.FAILED.name().equals(existingStatus)
                    && !DiagnosticOrderStatus.CLOSED.name().equals(existingStatus)
                    && (!completed || automaticFollowUp)) {
                // Still active (PENDING/legacy IN_PROGRESS/MANUAL_ENTRY/INVALID) — returned as-is. A
                // COMPLETED one too for an automatic follow-up, which must not test the visit again.
                return existing.get();
            }
            // FAILED, CLOSED and (on a user push) COMPLETED are never reused, even for the same visit —
            // all stay as-is for history, and a fresh push creates a brand new row instead of overwriting them.
        }

        Set<String> blocking = automaticFollowUp ? BLOCKING_STATUSES : PUSH_BLOCKING_STATUSES;
        if (latestForType.isPresent()
                && blocking.contains(latestForType.get().getStatus())
                && !visitCode.equals(latestForType.get().getVisitCode())) {
            DiagnosticOrder blocker = latestForType.get();
            logger.info("Duplicate order push suppressed for beneficiaryId={}, orderType={}: unresolved order id={} "
                            + "(visitCode={}, status={}) already exists — returning it instead of pushing a new order for visitCode={}",
                    beneficiaryId, orderType, blocker.getId(), blocker.getVisitCode(), blocker.getStatus(), visitCode);
            return blocker;
        }

        // No FAILED, CLOSED or COMPLETED order is ever reused above, so this is always a brand new row — a
        // beneficiary's diagnostic order history is a sequence of rows, not one row overwritten in place.
        DiagnosticOrder order = new DiagnosticOrder();
        order.setVanID(vanID);
        order.setParkingPlaceID(parkingPlaceID);
        order.setOrderEvent(orderEvent);
        order.setBeneficiaryId(beneficiaryId);
        order.setVisitCode(visitCode);
        order.setProviderServiceName(providerCode);
        order.setProviderCode(providerCode);
        order.setOrderType(orderType.name());
        order.setExternalOrderId(externalOrderId);
        boolean noVendor = !DiagnosticProviderFactory.isVendor(providerCode);
        order.setStatus(noVendor ? DiagnosticOrderStatus.MANUAL_ENTRY.name() : DiagnosticOrderStatus.PENDING.name());
        order.setPatientFirstName(patientFirstName);
        order.setPatientLastName(patientLastName);
        order.setPatientDateOfBirth(patientDateOfBirth);
        order.setPatientSex(patientSex);
        order.setCreatedBy(createdBy);
        order.setModifiedBy(createdBy);

        try {
            // vanSerialNo is set in the same commit as the insert, BEFORE the vendor push below. It used to
            // be set only after the push (which can take seconds or time out), leaving the row NULL for
            // van sync in the meantime.
            order = diagnosticOrderRepo.saveWithVanSerialNo(order);
        } catch (DataIntegrityViolationException dive) {
            Optional<DiagnosticOrder> winner = diagnosticOrderRepo
                    .findFirstByBeneficiaryIdAndVisitCodeAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, visitCode, orderType.name());
            if (winner.isPresent()) {
                logger.warn("Lost create race for beneficiaryId={}, visitCode={}, orderType={} — returning existing order id={}",
                        beneficiaryId, visitCode, orderType, winner.get().getId());
                return winner.get();
            }
            throw dive;
        }

        if (noVendor) {
            logger.info("No active vendor configured for orderType={}, beneficiaryId={} — order saved for manual entry",
                    orderType, beneficiaryId);
            // Status is MANUAL_ENTRY (set above) — awaiting manual entry via submitManualResult.
            // Already saved and stamped with vanSerialNo above, so no second save is needed.
            return order;
        }

        return pushToProvider(order, providerCode);
    }

    // Pushes an already-saved PENDING order to the vendor and saves the outcome — FAILED (with the
    // error) if the push is rejected or throws.
    private DiagnosticOrder pushToProvider(DiagnosticOrder order, String providerCode) {
        try {
            DiagnosticProvider provider = providerFactory.getProvider(providerCode);
            DiagnosticPushResult pushResult = provider.pushOrder(order);
            order.setPushResponseJson(pushResult.getRawResponseJson());
            if (pushResult.isSuccess()) {
                order.setProviderOrderId(pushResult.getProviderOrderId());
            } else {
                order.setStatus(DiagnosticOrderStatus.FAILED.name());
                order.setErrorMessage(pushResult.getErrorMessage());
            }
        } catch (Exception e) {
            logger.error("Failed to push order to provider, orderId={}: {}", order.getId(), e.getMessage());
            order.setStatus(DiagnosticOrderStatus.FAILED.name());
            order.setErrorMessage(e.getMessage());
        }
        order = diagnosticOrderRepo.save(order);
        // Check the field itself, not a point-in-time "isNew" flag — a flag computed before save()
        // goes stale forever once the row exists (e.g. this row was the "winner" of a lost create
        // race below, or a prior attempt crashed between save() and this line). Re-checking the
        // real value self-heals any row still stuck at NULL, on whichever call next touches it.
        if (order.getVanSerialNo() == null) diagnosticOrderRepo.updateVanSerialNo(order.getId());

        return order;
    }

    // Shared by createAndPushOrder (push with a reasonToClose*) and submitManualResult (manualResult
    // with a reasonToClose*) for the XRAY and MTB stages — resolves the same visit/provider/externalOrderId a normal push would, then
    // closes the order via saveRefusedOrder. Identical outcome regardless of which endpoint triggered it.
    private DiagnosticOrder closeOrder(Long beneficiaryId, DiagnosticOrderType orderType, String orderEvent,
                                       String patientFirstName, String patientLastName, String patientDateOfBirth, String patientSex,
                                       CloseReason close, String actingUserId) throws Exception {
        Integer vanID = campConfigService.getVanID();
        Integer parkingPlaceID = campConfigService.getParkingPlaceID();

        Long beneficiaryRegID = beneficiaryRepo.getRegIDFromBenId(beneficiaryId);
        if (beneficiaryRegID == null) {
            throw new Exception("No beneficiaryRegID found for beneficiaryId=" + beneficiaryId);
        }
        BenVisitDetail visit = tbStopVisitService.getOrCreateVisitForToday(beneficiaryRegID, null, actingUserId, vanID,
                parkingPlaceID);
        Long visitCode = visit.getVisitCode();

        String providerCode = providerFactory.getProviderCodeForOrderType(orderType);
        String externalOrderId = String.format("%s-%d-%s", UUID.randomUUID(), visitCode, orderType.name());
        return saveRefusedOrder(beneficiaryId, visitCode, orderType, orderEvent, providerCode, externalOrderId,
                patientFirstName, patientLastName, patientDateOfBirth, patientSex, close, actingUserId);
    }

    // manualResult's reasonToClose variant has no patient/orderEvent in its request — it sources them
    // from the beneficiary's own most recent order for this orderType (whatever its status), since that
    // information already exists there. No prior order at all means there's nothing to source it from.
    private DiagnosticOrder closeOrderManually(Long beneficiaryId, DiagnosticOrderType orderType,
                                               CloseReason close, String actingUserId) throws Exception {
        return withBeneficiaryLock(beneficiaryId, () -> {
            if (close.stage() == DiagnosticCloseStage.RIF) {
                return closeRifStageLocked(beneficiaryId, orderType, close.reason(), actingUserId);
            }
            DiagnosticOrder source = diagnosticOrderRepo
                    .findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, orderType.name())
                    .orElseThrow(() -> new Exception("No diagnostic order found for beneficiaryId=" + beneficiaryId
                            + ", orderType=" + orderType.name() + " — cannot close a record that was never created"));
            return closeOrder(beneficiaryId, orderType, source.getOrderEvent(), source.getPatientFirstName(),
                    source.getPatientLastName(), source.getPatientDateOfBirth(), source.getPatientSex(), close,
                    actingUserId);
        });
    }

    // Refusals are keyed to the latest order for this beneficiary+orderType (not the exact visitCode
    // of this request), since a refusal can be recorded outside the visit that originally created the
    // order. A COMPLETED, FAILED or already-CLOSED latest order is left untouched (treated as "not found")
    // and a new CLOSED row is created instead, so its history (e.g. a FAILED row's errorMessage) survives.
    // Refused orders are saved as-is and never pushed to the vendor.
    private DiagnosticOrder saveRefusedOrder(Long beneficiaryId, Long visitCode, DiagnosticOrderType orderType,
                                             String orderEvent, String providerCode, String externalOrderId, String patientFirstName,
                                             String patientLastName, String patientDateOfBirth, String patientSex, CloseReason close,
                                             String actingUserId) {
        Optional<DiagnosticOrder> latest = diagnosticOrderRepo
                .findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, orderType.name());
        if (latest.isPresent() && NON_REUSABLE_ON_CLOSE_STATUSES.contains(latest.get().getStatus())) {
            latest = Optional.empty();
        }

        DiagnosticOrder order = latest.orElseGet(DiagnosticOrder::new);
        if (order.getVanID() == null) {
            order.setVanID(campConfigService.getVanID());
            order.setParkingPlaceID(campConfigService.getParkingPlaceID());
        }
        if (latest.isEmpty()) {
            order.setOrderEvent(orderEvent);
            order.setBeneficiaryId(beneficiaryId);
            order.setVisitCode(visitCode);
            order.setProviderServiceName(providerCode);
            order.setProviderCode(providerCode);
            order.setOrderType(orderType.name());
            order.setExternalOrderId(externalOrderId);
            order.setPatientFirstName(patientFirstName);
            order.setPatientLastName(patientLastName);
            order.setPatientDateOfBirth(patientDateOfBirth);
            order.setPatientSex(patientSex);
            order.setCreatedBy(actingUserId);
        }
        order.setStatus(DiagnosticOrderStatus.CLOSED.name());
        order.setReasonToClose(close.stage(), close.reason());
        order.setErrorMessage(null);
        order.setModifiedBy(actingUserId);
        order.setManuallyEnteredBy(actingUserId);
        order.setProcessed("N");

        try {
            // A new CLOSED row gets its vanSerialNo in the same commit; a reused row keeps the one it has.
            order = diagnosticOrderRepo.saveWithVanSerialNo(order);
            notifyProviderOrderClosed(order, close.reason());
            return order;
        } catch (DataIntegrityViolationException dive) {
            Optional<DiagnosticOrder> winner = diagnosticOrderRepo
                    .findFirstByBeneficiaryIdAndVisitCodeAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, visitCode, orderType.name());
            if (winner.isPresent()) {
                logger.warn("Lost create race for beneficiaryId={}, visitCode={}, orderType={} — returning existing order id={}",
                        beneficiaryId, visitCode, orderType, winner.get().getId());
                return winner.get();
            }
            throw dive;
        }
    }

    @Override
    public void notifyProviderOrderClosed(DiagnosticOrder order, String reason) {
        String providerCode = order.getProviderCode();
        if (!DiagnosticProviderFactory.isVendor(providerCode)) {
            return; // no vendor was ever involved (manual-entry order)
        }
        if (order.getPushResponseJson() == null || order.getPushResponseJson().isEmpty()) {
            return; // never actually confirmed as pushed to the vendor — nothing to cancel there
        }
        try {
            DiagnosticCancelResult result = providerFactory.getProvider(providerCode).cancelOrder(order, reason);
            order.setCancelResponseJson(result.getRawResponseJson());
            order.setProcessed("N");
            diagnosticOrderRepo.save(order);
        } catch (Exception e) {
            // Transport-level failure only (unreachable, timeout) — a provider-level rejection is
            // already captured in the returned result above, not thrown.
            logger.warn("Failed to notify provider of order cancellation for externalOrderId={}: {}",
                    order.getExternalOrderId(), e.getMessage());
        }
    }

    @Override
    public DiagnosticOrderResultDto processResult(DiagnosticOrder order, DiagnosticPollResult pollResult) throws Exception {
        return processResult(order, pollResult, false, "SYSTEM");
    }

    // Saves a poll/manual outcome. Results are one tb_diagnostic_result row per test: the order's own
    // test (resultType = orderType) and, on MTB/MTB_PLUS orders, an MDR_RIF row once RIF data exists.
    private DiagnosticOrderResultDto processResult(DiagnosticOrder order, DiagnosticPollResult pollResult,
                                                   boolean writeBackWhenClosed, String actingUser) throws Exception {
        return processResult(order, pollResult, writeBackWhenClosed, actingUser, true);
    }

    // updateReferral = false: the result rows, documents and order are saved, but tb_suspected is not written
    // (a superseded order's late correction must not overwrite the beneficiary's current referral).
    private DiagnosticOrderResultDto processResult(DiagnosticOrder order, DiagnosticPollResult pollResult,
                                                   boolean writeBackWhenClosed, String actingUser,
                                                   boolean updateReferral) throws Exception {
        Optional<DiagnosticResult> existingMain = mainResult(order);
        Optional<DiagnosticResult> existingRif = rifResult(order);
        boolean hasRif = hasRifData(pollResult);
        // The MTB result no longer calls for RIF (e.g. the vendor corrected a positive to negative) and
        // no RIF result came with it: the stored RIF row is stale and is invalidated below.
        boolean dropRif = existingRif.isPresent() && !hasRif && rifNoLongerNeeded(order, pollResult.getResultSummary());
        // A poll that brings nothing new must not rewrite the rows: every rewrite resets processed
        // (so MMU re-uploads the order) and would re-send it to every tablet.
        String mainDeviceId = mainDeviceId(order, existingMain, pollResult);
        boolean mainUnchanged = existingMain.isPresent() && sameMainResult(order, existingMain.get(), pollResult)
                && (mainDeviceId == null || mainDeviceId.equals(existingMain.get().getDeviceId()));
        String rifDeviceId = rifDeviceId(order, existingRif, pollResult);
        boolean rifUnchanged = !dropRif
                && (!hasRif || (existingRif.isPresent() && sameRifResult(existingRif.get(), pollResult)
                    && (rifDeviceId == null || rifDeviceId.equals(existingRif.get().getDeviceId()))));
        boolean orderUnchanged = sameOrderStatus(order, pollResult);
        if (mainUnchanged && rifUnchanged && orderUnchanged && !writeBackWhenClosed) {
            ingestAssets(order, pollResult);
            diagnosticOrderRepo.recordUnchangedPoll(order.getId(), new Timestamp(System.currentTimeMillis()),
                    order.getRetryCount());
            DiagnosticOrderResultDto unchanged = toResultDto(order);
            applyResults(unchanged, existingMain.orElse(null), existingRif.orElse(null));
            return unchanged;
        }

        DiagnosticResult main = saveResultRow(order, existingMain, order.getOrderType(), actingUser, row -> {
            row.setProviderStatus(mainRowStatus(order, pollResult));
            row.setResultSummary(pollResult.getResultSummary());
            // The vendor embeds each asset's base64 file content directly inline in its response body
            // when assets are requested — never persist that raw JSON verbatim (it's unencrypted, unlike
            // the same content on local disk). Only store rawResponseJson from the asset-free call.
            if (pollResult.getAssets() == null || pollResult.getAssets().isEmpty()) {
                row.setRawResponseJson(pollResult.getRawResponseJson());
            }
            row.setTbPresence(pollResult.getTbPresence());
            row.setTbConfidence(pollResult.getTbConfidence());
            // mainDeviceId is the recorded device when there is one, so a recorded device is never replaced.
            if (mainDeviceId != null) row.setDeviceId(mainDeviceId);
        });
        DiagnosticResult rif = existingRif.orElse(null);
        if (hasRif) {
            rif = saveResultRow(order, existingRif, DiagnosticResultType.MDR_RIF.name(), actingUser, row -> {
                row.setProviderStatus(rifStatus(pollResult));
                row.setResultSummary(blankToNull(pollResult.getDrugResistanceSummary()));
                row.setDrugResistancePresence(pollResult.getDrugResistancePresence());
                if (rifDeviceId != null) row.setDeviceId(rifDeviceId);
            });
        } else if (dropRif) {
            DiagnosticResult stale = existingRif.get();
            logger.warn("Invalidating MDR_RIF result '{}' for externalOrderId={}: MTB result is now '{}'",
                    stale.getResultSummary(), order.getExternalOrderId(), pollResult.getResultSummary());
            stale.setDeleted(true);
            stale.setModifiedBy(actingUser);
            diagnosticResultRepo.save(stale);
            rif = null;
        }

        ingestAssets(order, pollResult);

        order.setStatus(pollResult.getStatus().name());
        order.setErrorMessage(pollResult.getErrorMessage());
        if (pollResult.getProviderOrderId() != null) {
            order.setProviderOrderId(pollResult.getProviderOrderId());
        }
        order.setLastPolledAt(new Timestamp(System.currentTimeMillis()));
        order.setModifiedBy(actingUser);
        order.setProcessed("N");
        diagnosticOrderRepo.save(order);

        // writeBackWhenClosed is set by the manual paths (manual entry, closing the RIF test, the
        // vendor replacing a manual result) and for invalid outcomes. On those paths a positive MTB
        // still waiting for RIF (PENDING for a vendor order, MANUAL_ENTRY without one) is written to
        // tb_suspected straight away too; mdrRifResult follows when RIF is in.
        // An INVALID result is written back too (as the invalid outcome was before); the machine's
        // retest result overwrites it later.
        if (updateReferral && (DiagnosticOrderStatus.COMPLETED.name().equals(order.getStatus())
                || DiagnosticOrderStatus.INVALID.name().equals(order.getStatus())
                || (DiagnosticOrderStatus.FAILED.name().equals(order.getStatus()) && main.getResultSummary() != null)
                || (writeBackWhenClosed && DiagnosticOrderStatus.CLOSED.name().equals(order.getStatus()))
                || (writeBackWhenClosed && main.getResultSummary() != null
                    && (DiagnosticOrderStatus.MANUAL_ENTRY.name().equals(order.getStatus())
                        || DiagnosticOrderStatus.PENDING.name().equals(order.getStatus()))))) {
            recordTbSuspectedResult(order, main, rif != null ? rif.getResultSummary() : null, dropRif);
        }

        DiagnosticOrderResultDto dto = toResultDto(order);
        applyResults(dto, main, rif);
        return dto;
    }

    // Inserts or updates one result row of this order. Only a first insert can lose a race (unique
    // external_order_id + result_type); then the winner's row is returned. Any other integrity failure
    // means the result was not saved, so the order must not move on without it.
    private DiagnosticResult saveResultRow(DiagnosticOrder order, Optional<DiagnosticResult> existing, String resultType,
                                           String actingUser, java.util.function.Consumer<DiagnosticResult> fill) {
        // No live row: reuse a soft-deleted one (e.g. an invalidated MDR_RIF row) if there is one, since
        // the unique (external_order_id, result_type) key still covers it and a new insert would fail.
        DiagnosticResult row = existing
                .or(() -> diagnosticResultRepo.findByExternalOrderIdAndResultType(order.getExternalOrderId(), resultType))
                .orElseGet(DiagnosticResult::new);
        row.setDeleted(false);
        row.setExternalOrderId(order.getExternalOrderId());
        row.setResultType(resultType);
        row.setBeneficiaryId(order.getBeneficiaryId());
        fill.accept(row);
        row.setCreatedBy(row.getCreatedBy() != null ? row.getCreatedBy() : actingUser);
        row.setModifiedBy(actingUser);
        if (row.getVanID() == null) {
            // Inherit from the parent order rather than re-reading Redis — the result belongs
            // to whichever van originated the order, not whichever van happens to be polling now.
            row.setVanID(order.getVanID());
            row.setParkingPlaceID(order.getParkingPlaceID());
        }
        boolean insert = row.getId() == null;
        try {
            // Insert and vanSerialNo commit together; returns the saved row, not the possibly stale input.
            return diagnosticResultRepo.saveWithVanSerialNo(row);
        } catch (DataIntegrityViolationException dive) {
            if (!insert) throw dive;
            logger.warn("Lost result upsert race for externalOrderId={}, resultType={}",
                    order.getExternalOrderId(), resultType);
            return diagnosticResultRepo
                    .findByExternalOrderIdAndResultTypeAndDeletedFalse(order.getExternalOrderId(), resultType)
                    .orElseThrow(() -> dive); // no winner: the insert failed for another reason
        }
    }

    // Device for the order's own test row, by the order's own mode (fixed when it was created, so a later Camp
    // Setup switch doesn't change it), read when the result is saved:
    //   government (MANUAL) order: X-ray -> diagnostic.govt.xray.device-id; MTB -> diagnostic.govt.truenat.device-id
    //   ProRad (INTEGRATED) order: X-ray -> diagnostic.xray.device-id; MTB -> the vendor's TruelabId (none when
    //                              the result is entered by hand and the vendor hasn't sent one)
    // Once recorded, a device is kept: a later poll, manual entry, vendor result or env change never replaces it.
    String mainDeviceId(DiagnosticOrder order, Optional<DiagnosticResult> existing, DiagnosticPollResult p) {
        String recorded = existing.map(DiagnosticResult::getDeviceId).orElse(null);
        if (recorded != null) return recorded;
        boolean xray = DiagnosticOrderType.XRAY_CHEST.name().equals(order.getOrderType());
        if (isManualModeOrder(order)) {
            return configuredDeviceId(xray ? govtXrayDeviceId : govtTruenatDeviceId);
        }
        return xray ? configuredDeviceId(xrayDeviceId) : blankToNull(p.getMainDeviceId());
    }

    // Device for the RIF row of an MTB/MTB_PLUS order (RIF runs on the same TrueNat), same rules as mainDeviceId:
    // government order -> diagnostic.govt.truenat.device-id; ProRad order -> the vendor's RIF TruelabId. Kept once
    // recorded.
    String rifDeviceId(DiagnosticOrder order, Optional<DiagnosticResult> existing, DiagnosticPollResult p) {
        String recorded = existing.map(DiagnosticResult::getDeviceId).orElse(null);
        if (recorded != null) return recorded;
        return isManualModeOrder(order) ? configuredDeviceId(govtTruenatDeviceId)
                : blankToNull(p.getDrugResistanceDeviceId());
    }

    // An env device ID, or null when it isn't set (blank, or a CI placeholder "@env.X@" left unresolved).
    private static String configuredDeviceId(String value) {
        String v = blankToNull(value);
        return v == null || (v.startsWith("@") && v.endsWith("@")) ? null : v;
    }

    // Placed while Camp Setup had this order type's device on MANUAL: provider GOVERNMENT (no provider on orders
    // created before GOVERNMENT existed, or with no vendor configured). Decided per order, not by the current
    // Camp Setup, so a mode switch doesn't change orders already placed.
    static boolean isManualModeOrder(DiagnosticOrder order) {
        return !DiagnosticProviderFactory.isVendor(order.getProviderCode());
    }

    // The order's own test row (X-ray, MTB or MTB_PLUS).
    private Optional<DiagnosticResult> mainResult(DiagnosticOrder order) {
        if (order.getExternalOrderId() == null) return Optional.empty();
        return diagnosticResultRepo.findByExternalOrderIdAndResultTypeAndDeletedFalse(
                order.getExternalOrderId(), order.getOrderType());
    }

    // The order's own test already has a result (vendor's or entered by hand).
    private boolean hasMainResult(DiagnosticOrder order) {
        return mainResult(order).map(r -> blankToNull(r.getResultSummary()) != null).orElse(false);
    }

    // Automatic counterpart of manualResult's retest marking (markRetestsSubmitted), for a result the
    // vendor sends (scheduled poll or /order/poll). Marks the same rows the same way, so the changes feed
    // sends the app the same {"type":"cxrAssessment","op":"delete","data":{"retestRequestId":..}}.
    // Called under the beneficiary lock, before the vendor result is saved:
    //  - only the order's first result counts (the vendor sent a result and none is stored yet), so a
    //    later update of the same test (e.g. RIF coming in, a re-poll) never resolves a retest the doctor
    //    asked for after that first result;
    //  - the retest key is read here, before the save, as manualResult reads it;
    //  - a failure throws before the result is saved, so the order stays open and the next poll (or the
    //    caller of /order/poll) tries again — the automatic version of the app resending manualResult.
    //    Marking again is harmless (markSubmitted marks only what is still pending).
    private void markRetestsForVendorResult(DiagnosticOrder order, DiagnosticPollResult vendor) {
        if (vendor == null || blankToNull(vendor.getResultSummary()) == null || hasMainResult(order)) {
            return;
        }
        try {
            long upToKey = retestRequestService.latestRequestKey();
            List<Long> marked = retestRequestService.markSubmitted(order.getBeneficiaryId(), order.getOrderType(),
                    "SYSTEM", upToKey);
            if (!marked.isEmpty()) {
                logger.info("Retest(s) {} marked submitted by vendor result: beneficiaryId={}, orderType={}, orderId={}",
                        marked, order.getBeneficiaryId(), order.getOrderType(), order.getId());
            }
        } catch (Exception e) {
            logger.error("Could not mark retest submitted for vendor result: beneficiaryId={}, orderType={}, "
                    + "orderId={}: {}", order.getBeneficiaryId(), order.getOrderType(), order.getId(), e.getMessage(), e);
            throw new IllegalStateException("Vendor result not saved: the Clinical Specialist retest could not be "
                    + "marked done (" + e.getMessage() + ") — it is retried on the next poll", e);
        }
    }

    // Whether a result row shows its test has started: it has a result, or a status past waiting (e.g.
    // IN_PROGRESS, COMPLETED, INVALID, FAILED). A PENDING poll with no result also writes a row, empty and
    // PENDING: that is only a placeholder, not a test.
    private static boolean testStarted(DiagnosticResult row) {
        if (blankToNull(row.getResultSummary()) != null) return true;
        String status = blankToNull(row.getProviderStatus());
        return status != null && !DiagnosticOrderStatus.PENDING.name().equalsIgnoreCase(status)
                && !DiagnosticOrderStatus.MANUAL_ENTRY.name().equalsIgnoreCase(status);
    }

    // The MDR RIF row of an MTB/MTB_PLUS order, once its RIF test exists.
    private Optional<DiagnosticResult> rifResult(DiagnosticOrder order) {
        if (order.getExternalOrderId() == null || !TrueNatResultRules.isTrueNat(order.getOrderType())) {
            return Optional.empty();
        }
        return diagnosticResultRepo.findByExternalOrderIdAndResultTypeAndDeletedFalse(
                order.getExternalOrderId(), DiagnosticResultType.MDR_RIF.name());
    }

    // A TrueNat order whose MTB result is known and isn't positive: no RIF test applies to it.
    private static boolean rifNoLongerNeeded(DiagnosticOrder order, String mtbSummary) {
        return TrueNatResultRules.isTrueNat(order.getOrderType())
                && blankToNull(mtbSummary) != null && !TrueNatResultRules.needsMdrRif(mtbSummary);
    }

    private static boolean hasRifData(DiagnosticPollResult p) {
        return blankToNull(p.getDrugResistanceSummary()) != null || p.getDrugResistanceStatus() != null
                || p.getDrugResistancePresence() != null;
    }

    // RIF row status: the vendor's RIF component status, else COMPLETED once a RIF result exists.
    private static String rifStatus(DiagnosticPollResult p) {
        if (p.getDrugResistanceStatus() != null) return p.getDrugResistanceStatus();
        return DiagnosticOrderStatus.COMPLETED.name();
    }

    // Best-effort link from a diagnostic order back to the tb_suspected referral that presumably
    // prompted it. Not every diagnostic order originates from a TB referral, so a miss here is
    // expected and must never fail/block the push or result flow — just log and move on.
    private TBSuspected findTbSuspected(Long beneficiaryId) {
        TBSuspected tbSuspected = tbSuspectedRepo.findFirstByBenIdOrderByCreatedDateDesc(beneficiaryId);
        if (tbSuspected == null) {
            logger.warn("No tb_suspected row for beneficiaryId={} — skipping write-back", beneficiaryId);
        }
        return tbSuspected;
    }

    // drugResistanceSummary is the MDR RIF result the vendor runs on the same MTB order when MTB is
    // positive; null when no RIF test ran (MTB negative, manual entry), so an earlier value is kept —
    // unless clearRif: this order's RIF result was invalidated, so the value it wrote is cleared.
    // tb_suspected holds one result per test for the beneficiary: once a newer order of the same type has a
    // result, an older order's result (e.g. the back-fill replacing its manual result with the vendor's, after
    // a retest was ordered) is not written over it. The older order's own result rows are still saved.
    private void recordTbSuspectedResult(DiagnosticOrder order, DiagnosticResult result, String drugResistanceSummary,
                                         boolean clearRif) {
        if (order.getId() != null && diagnosticOrderRepo.hasNewerOrderWithResult(order.getBeneficiaryId(),
                order.getOrderType(), order.getId())) {
            logger.info("Skipping tb_suspected write-back for orderId={} (beneficiaryId={}, orderType={}): a newer "
                    + "order of this type already has a result", order.getId(), order.getBeneficiaryId(),
                    order.getOrderType());
            return;
        }
        TBSuspected tbSuspected = findTbSuspected(order.getBeneficiaryId());
        if (tbSuspected == null) return;
        DiagnosticOrderType type = DiagnosticOrderType.fromCode(order.getOrderType());
        if (type == DiagnosticOrderType.XRAY_CHEST) {
            tbSuspected.setIsChestXRayDone(true);
            tbSuspected.setChestXRayResult(result.getResultSummary());
        } else if (type == DiagnosticOrderType.MTB){
            tbSuspected.setIsSputumCollected(true);
            tbSuspected.setSputumTestResult(result.getResultSummary());
        } else if (type == DiagnosticOrderType.MDR_RIF) {
            // Legacy MDR_RIF order: its own result is the RIF result (as written back before MDR RIF
            // moved onto the MTB order)
            tbSuspected.setIsSputumCollected(true);
            if (result.getResultSummary() != null) {
                tbSuspected.setMdrRifResult(result.getResultSummary());
            }
        }
        // MDR RIF runs on both TrueNat order types (MTB and MTB_PLUS) after a positive MTB result
        if (TrueNatResultRules.isTrueNat(order.getOrderType()) && (drugResistanceSummary != null || clearRif)) {
            tbSuspected.setMdrRifResult(drugResistanceSummary);
        }
        tbSuspected.setProcessed("N");
        tbSuspectedRepo.save(tbSuspected);
    }

    // Shared by processResult (single combined save+ingest call, e.g. submitManualResult) and
    // pollOnce's second, asset-only call (which must NOT re-save the already-saved result/order
    // fields a second time).
    private void ingestAssets(DiagnosticOrder order, DiagnosticPollResult pollResult) {
        if (pollResult.getAssets() == null) {
            return;
        }
        for (DiagnosticDocumentAsset asset : pollResult.getAssets()) {
            try {
                diagnosticDocumentService.ingestAsset(order.getBeneficiaryId(), order.getOrderType(),
                        order.getExternalOrderId(), asset);
            } catch (Exception e) {
                logger.error("Failed to ingest document asset for orderId={}, assetType={}, fileName={}: {}",
                        order.getId(), asset.getType(), asset.getFileName(), e.getMessage());
            }
        }
    }

    // The scheduler loads its due-for-poll batch at the start of a tick and polls each order in turn, so
    // by the time an order's turn comes it may have been completed/closed by a manual entry. Polling and
    // saving that stale copy would overwrite the manual result (whole-row save, no @Version), so the
    // order is re-read under the beneficiary lock and skipped unless it is still awaiting a result.
    // Failures are recorded on that same fresh row, inside the lock, for the same reason.
    @Override
    public DiagnosticPollResult pollOnce(DiagnosticOrder order) throws Exception {
        Optional<DiagnosticPollResult> polled = withBeneficiaryLockIfFree(order.getBeneficiaryId(), () -> {
            Optional<DiagnosticOrder> current = findOutstandingOrder(order.getId());
            if (current.isEmpty()) {
                logger.info("Skipping poll for orderId={}: no longer PENDING/IN_PROGRESS", order.getId());
                return null;
            }
            DiagnosticOrder fresh = current.get();
            try {
                return pollOnceLocked(fresh);
            } catch (Exception e) {
                int retries = (fresh.getRetryCount() == null ? 0 : fresh.getRetryCount()) + 1;
                if (java.util.Objects.equals(fresh.getErrorMessage(), e.getMessage())) {
                    // Same failure as last time: only the attempt is recorded (see recordUnchangedPoll).
                    diagnosticOrderRepo.recordUnchangedPoll(fresh.getId(), new Timestamp(System.currentTimeMillis()), retries);
                } else {
                    fresh.setRetryCount(retries);
                    fresh.setLastPolledAt(new Timestamp(System.currentTimeMillis()));
                    fresh.setErrorMessage(e.getMessage());
                    fresh.setModifiedBy("SYSTEM");
                    fresh.setProcessed("N");
                    diagnosticOrderRepo.save(fresh);
                }
                throw e;
            }
        });
        if (polled.isEmpty()) {
            logger.debug("Poll for orderId={} skipped or deferred (beneficiary busy / order resolved)", order.getId());
        }
        return polled.orElse(null);
    }

    // Same stale-copy problem as pollOnce: the daily expiry batch is loaded up front, so each order is
    // re-read under the lock and only closed if it is still outstanding.
    @Override
    public void expireOrder(DiagnosticOrder order, String reason) throws Exception {
        withBeneficiaryLock(order.getBeneficiaryId(), () -> {
            Optional<DiagnosticOrder> current = findOutstandingOrder(order.getId());
            if (current.isEmpty()) {
                logger.info("Skipping expiry for orderId={}: no longer PENDING/IN_PROGRESS", order.getId());
                return null;
            }
            DiagnosticOrder fresh = current.get();
            fresh.setStatus(DiagnosticOrderStatus.CLOSED.name());
            fresh.setReasonToClose(stageOf(fresh), reason);
            fresh.setLastPolledAt(new Timestamp(System.currentTimeMillis()));
            fresh.setModifiedBy("SYSTEM");
            fresh.setProcessed("N");
            diagnosticOrderRepo.save(fresh);
            notifyProviderOrderClosed(fresh, reason);
            return null;
        });
    }

    // Same stale-copy rule as pollOnce: re-read under the lock, so an order that was reopened, deleted
    // or got its documents after the batch was loaded is skipped instead of polled again.
    @Override
    public boolean fetchMissingDocuments(DiagnosticOrder order) throws Exception {
        Optional<Boolean> received = withBeneficiaryLockIfFree(order.getBeneficiaryId(), () -> {
            Optional<DiagnosticOrder> current = diagnosticOrderRepo.findById(order.getId())
                    .filter(o -> !Boolean.TRUE.equals(o.getDeleted()))
                    .filter(o -> DiagnosticOrderStatus.COMPLETED.name().equals(o.getStatus()));
            if (current.isEmpty()) {
                logger.info("Skipping document fetch for orderId={}: no longer COMPLETED", order.getId());
                return false;
            }
            DiagnosticOrder fresh = current.get();
            DiagnosticPollResult vendor = providerFactory.getProvider(fresh.getProviderCode()).pollResult(fresh, true);
            if (vendor == null) {
                return false;
            }
            boolean gotDocuments = vendor.getAssets() != null && !vendor.getAssets().isEmpty();
            if (gotDocuments) {
                ingestAssets(fresh, vendor);
            } else {
                logger.info("Vendor returned no documents yet for orderId={}", fresh.getId());
            }
            boolean overwritten = overwriteWithVendorResult(fresh, vendor);
            return gotDocuments || overwritten;
        });
        return received.orElse(false);
    }

    // The vendor's result matches the manual one, so nothing is rewritten — only the device that ran each
    // test (TruelabId) is recorded on its row, where none is recorded yet (a recorded device is kept). tb_suspected is left alone: it holds the beneficiary's latest
    // referral, which may belong to a newer order. The order is flagged so MMU uploads the rows again.
    private void recordVendorDevices(DiagnosticOrder order, DiagnosticResult main, String mainDeviceId,
                                     DiagnosticResult rif, String rifDeviceId) {
        boolean mainChanged = setDeviceIfEmpty(main, mainDeviceId);
        boolean rifChanged = setDeviceIfEmpty(rif, rifDeviceId);
        if (!mainChanged && !rifChanged) return;
        if (mainChanged) diagnosticResultRepo.save(main);
        if (rifChanged) diagnosticResultRepo.save(rif);
        order.setProcessed("N");
        diagnosticOrderRepo.save(order);
    }

    private static boolean setDeviceIfEmpty(DiagnosticResult row, String deviceId) {
        if (row == null || deviceId == null || row.getDeviceId() != null) return false;
        row.setDeviceId(deviceId);
        return true;
    }

    // Document back-fill of a COMPLETED order (polled or entered by hand): the stored result is replaced by the
    // vendor's wherever the vendor sends a value and it differs: the MTB / X-ray result and its status, TB
    // presence / confidence, and the MDR RIF result and status. Anything the vendor doesn't send (e.g. RIF still
    // running, a missing confidence, the raw response, manuallyEnteredBy and the other order fields) keeps what
    // is stored. The device the vendor reports (TrueNat TruelabId) is only filled in where none is recorded.
    // The order status is then worked out the same way as for manual entry, and the result row and
    // tb_suspected are rewritten via processResult.
    // Superseded order (the beneficiary has a newer order of the same type): only this order's result rows and
    // documents are updated. tb_suspected (one row per beneficiary, holding the newer order's result) and the MTB
    // follow-ups (which would act on the newer X-ray's MTB order) are left to the newer order.
    private boolean overwriteWithVendorResult(DiagnosticOrder order, DiagnosticPollResult vendor) throws Exception {
        boolean superseded = isSuperseded(order);
        DiagnosticResult storedMain = mainResult(order).orElse(null);
        DiagnosticResult storedRif = rifResult(order).orElse(null);
        String storedSummary = storedMain != null ? storedMain.getResultSummary() : null;
        String storedRifSummary = storedRif != null ? storedRif.getResultSummary() : null;

        String vendorSummary = blankToNull(vendor.getResultSummary());
        String vendorRif = blankToNull(vendor.getDrugResistanceSummary());
        boolean summaryChanged = vendorSummary != null && !vendorSummary.equalsIgnoreCase(
                storedSummary == null ? "" : storedSummary.trim());
        boolean rifChanged = vendorRif != null && !vendorRif.equalsIgnoreCase(
                storedRifSummary == null ? "" : storedRifSummary.trim());
        // A RIF status change with no RIF result (e.g. the vendor's RIF test FAILED) counts too.
        String vendorRifStatus = vendor.getDrugResistanceStatus();
        boolean rifStatusChanged = vendorRifStatus != null && !vendorRifStatus.equalsIgnoreCase(
                storedRif != null && storedRif.getProviderStatus() != null ? storedRif.getProviderStatus() : "");
        // The vendor's MTB test status goes with the vendor's MTB result: used (and compared) only when
        // the vendor has an MTB result. Without one the stored manual result is kept, and its row
        // status is worked out from it (mainRowStatus).
        String vendorMainStatus = vendorSummary != null ? vendor.getMainStatus() : null;
        boolean mainStatusChanged = vendorMainStatus != null && !vendorMainStatus.equalsIgnoreCase(
                storedMain != null && storedMain.getProviderStatus() != null ? storedMain.getProviderStatus() : "");
        boolean presenceChanged = vendor.getTbPresence() != null
                && !vendor.getTbPresence().equals(storedMain != null ? storedMain.getTbPresence() : null);
        boolean confidenceChanged = vendor.getTbConfidence() != null
                && !vendor.getTbConfidence().equals(storedMain != null ? storedMain.getTbConfidence() : null);
        if (!summaryChanged && !rifChanged && !rifStatusChanged && !mainStatusChanged
                && !presenceChanged && !confidenceChanged) {
            // Device-only update (X-ray rows take this camp's configured device, never the vendor's).
            boolean xray = DiagnosticOrderType.XRAY_CHEST.name().equals(order.getOrderType());
            recordVendorDevices(order, storedMain, xray ? null : blankToNull(vendor.getMainDeviceId()),
                    storedRif, blankToNull(vendor.getDrugResistanceDeviceId()));
            // The vendor confirms the manual X-ray result: if it calls for MTB (TB Presumptive / Abnormal),
            // place the MTB order the same as when the vendor's result differs. If the X-ray already has its
            // MTB order (placed for the manual entry, even if since closed), nothing is created.
            // (Only COMPLETED orders reach the document back-fill, so this is a completed X-ray.)
            if (vendorSummary != null && !superseded) {
                pushMtbOrderAfterPositiveXray(order, vendorSummary);
            }
            return false;
        }

        String summary = vendorSummary != null ? vendorSummary : storedSummary;
        // Each field: the vendor's value when it sends one, otherwise what is stored.
        Boolean tbPresence = vendor.getTbPresence() != null ? vendor.getTbPresence()
                : (storedMain != null ? storedMain.getTbPresence() : null);
        Double tbConfidence = vendor.getTbConfidence() != null ? vendor.getTbConfidence()
                : (storedMain != null ? storedMain.getTbConfidence() : null);
        // The stored RIF is kept only while the MTB result still calls for RIF; once the vendor's MTB
        // isn't positive, a RIF result the vendor didn't send is dropped (processResult invalidates it).
        DiagnosticResult keptRif = rifNoLongerNeeded(order, summary) ? null : storedRif;
        String rifSummary = vendorRif != null ? vendorRif
                : (keptRif != null ? keptRif.getResultSummary() : null);
        Boolean drugResistance = vendorRif != null ? TrueNatResultRules.classifyDrugResistance(vendorRif)
                : (keptRif != null ? keptRif.getDrugResistancePresence() : null);
        String rifStatus = vendorRifStatus != null ? vendorRifStatus
                : vendorRif != null ? DiagnosticOrderStatus.COMPLETED.name()
                : (keptRif != null ? keptRif.getProviderStatus() : null);

        // Same rules as the poll. A test the vendor reports FAILED makes the order FAILED; an invalid result
        // (X-ray "AI Invalid ...", MTB or RIF "Error-2" / "Invalid/Error") closes it and the test is retaken on a
        // new order.
        // Otherwise it stays COMPLETED: a positive MTB with no RIF yet is picked up again by the
        // back-fill until the vendor's RIF report arrives.
        boolean trueNat = TrueNatResultRules.isTrueNat(order.getOrderType());
        DiagnosticOrderStatus status = trueNat && DiagnosticOrderStatus.FAILED.equals(vendor.getStatus())
                ? DiagnosticOrderStatus.FAILED : DiagnosticOrderStatus.COMPLETED;
        // The raw response isn't stored from this call (it carries the assets inline): the stored one is kept.
        String rawResponseJson = storedMain != null ? storedMain.getRawResponseJson() : null;
        String errorMessage = vendor.getErrorMessage() != null ? vendor.getErrorMessage() : order.getErrorMessage();
        DiagnosticPollResult merged = new DiagnosticPollResult(status, null, summary, rawResponseJson, null,
                errorMessage, tbPresence, tbConfidence, drugResistance, rifSummary, rifStatus);
        merged.setMainStatus(vendorMainStatus);
        // The vendor's TrueNat devices; processResult keeps a device already recorded (X-ray uses the env one).
        merged.setMainDeviceId(blankToNull(vendor.getMainDeviceId()));
        merged.setDrugResistanceDeviceId(blankToNull(vendor.getDrugResistanceDeviceId()));
        if (status == DiagnosticOrderStatus.COMPLETED && isInvalidPollResult(order, merged)) {
            merged.setStatus(DiagnosticOrderStatus.CLOSED);
        }
        status = merged.getStatus();

        logger.warn("Overwriting stored result with vendor's (document back-fill) for orderId={} (externalOrderId={}): "
                        + "{} '{}' -> '{}', MDR_RIF '{}' -> '{}', status {} -> {}",
                order.getId(), order.getExternalOrderId(), order.getOrderType(), storedSummary, summary,
                storedRifSummary, rifSummary, order.getStatus(), status);
        if (superseded) {
            logger.warn("orderId={} is superseded by a newer {} order for beneficiaryId={}: its result rows are "
                    + "updated, but tb_suspected and the MTB follow-ups are left to the newer order",
                    order.getId(), order.getOrderType(), order.getBeneficiaryId());
        }
        processResult(order, merged, true, "SYSTEM", !superseded);
        if (superseded) {
            return true; // no follow-ups: the newer order decides MTB / retakes
        }
        if (summaryChanged && status == DiagnosticOrderStatus.COMPLETED) {
            followUpCorrectedXray(order, storedSummary, summary);
        } else if (status == DiagnosticOrderStatus.CLOSED) {
            // The vendor's real result is invalid ("AI Invalid ..." X-ray, "Error-2" MTB/RIF): the test is retaken.
            retakeOrKeepRetryable(order, invalidSummary(merged));
        }
        return true;
    }

    // A newer order of the same test (MTB and MTB_PLUS count as one) exists for this beneficiary, in any status.
    private boolean isSuperseded(DiagnosticOrder order) {
        if (order.getCreatedDate() == null) return false;
        List<String> types = TrueNatResultRules.isTrueNat(order.getOrderType())
                ? List.of(DiagnosticOrderType.MTB.name(), DiagnosticOrderType.MTB_PLUS.name())
                : List.of(order.getOrderType());
        return diagnosticOrderRepo.existsByBeneficiaryIdAndOrderTypeInAndDeletedFalseAndCreatedDateAfter(
                order.getBeneficiaryId(), types, order.getCreatedDate());
    }

    // The vendor's real X-ray result replaced a different manual one. The MTB follow-up goes with it:
    //   Normal -> TB Presumptive / Abnormal : place the MTB order now
    //   TB Presumptive <-> Abnormal        : nothing (MTB was already called for)
    //   TB Presumptive / Abnormal -> Normal : cancel the MTB order placed for the manual result
    private void followUpCorrectedXray(DiagnosticOrder xray, String manualSummary, String vendorSummary) {
        if (!DiagnosticOrderType.XRAY_CHEST.name().equals(xray.getOrderType())) return;
        boolean neededBefore = xrayNeedsMtb(manualSummary);
        boolean neededNow = xrayNeedsMtb(vendorSummary);
        if (!neededBefore && neededNow) {
            pushMtbOrderAfterPositiveXray(xray, vendorSummary);
        } else if (neededBefore && !neededNow) {
            cancelMtbOrderAfterXray(xray, manualSummary, vendorSummary);
        }
    }

    // Closes the MTB order placed for an X-ray result that turned out not to need it: the beneficiary's
    // latest MTB order created on/after the X-ray order, and only while no test has been done on it
    // (PENDING or MANUAL_ENTRY with no result). One with a result, or already completed/closed, is left
    // as it is. Closed with reason_to_close_mtb (kept for history) and cancelled on the vendor too.
    // The caller holds the beneficiary lock. Never throws — the saved X-ray result must stand.
    private void cancelMtbOrderAfterXray(DiagnosticOrder xray, String manualSummary, String vendorSummary) {
        try {
            DiagnosticOrder mtb = mtbFollowUpOf(xray).orElse(null);
            if (mtb == null) {
                logger.info("No MTB order placed after X-ray orderId={} to cancel (X-ray '{}' -> '{}')",
                        xray.getId(), manualSummary, vendorSummary);
                return;
            }
            boolean notStarted = (DiagnosticOrderStatus.PENDING.name().equals(mtb.getStatus())
                    || DiagnosticOrderStatus.MANUAL_ENTRY.name().equals(mtb.getStatus()))
                    && mainResult(mtb).map(r -> !testStarted(r)).orElse(true);
            if (!notStarted) {
                logger.warn("Not cancelling MTB orderId={} (status={}) after X-ray orderId={} corrected '{}' -> '{}': "
                                + "its test has already started or finished",
                        mtb.getId(), mtb.getStatus(), xray.getId(), manualSummary, vendorSummary);
                return;
            }
            String reason = "X-ray result corrected from '" + manualSummary + "' to '" + vendorSummary
                    + "'; MTB test not needed";
            mtb.setStatus(DiagnosticOrderStatus.CLOSED.name());
            mtb.setReasonToClose(DiagnosticCloseStage.MTB, reason);
            mtb.setModifiedBy("SYSTEM");
            mtb.setProcessed("N");
            diagnosticOrderRepo.save(mtb);
            notifyProviderOrderClosed(mtb, reason);
            logger.info("Cancelled MTB orderId={} (externalOrderId={}) after X-ray orderId={} corrected '{}' -> '{}'",
                    mtb.getId(), mtb.getExternalOrderId(), xray.getId(), manualSummary, vendorSummary);
        } catch (Exception e) {
            logger.error("Failed to cancel MTB order after X-ray orderId={} corrected to '{}': {}",
                    xray.getId(), vendorSummary, e.getMessage());
        }
    }

    // providerStatus of the order's own test row (X-ray / MTB / MTB_PLUS), kept apart from the order
    // status: a finished MTB is COMPLETED while the order stays PENDING / INVALID / CLOSED over its RIF
    // test (whose row carries the RIF status). The vendor's component status when it gave one;
    // otherwise (manual entry, a manual result kept over an empty vendor one, the vendor replacing a
    // manual result, closing RIF) COMPLETED for a valid MTB result, else the order status.
    private static String mainRowStatus(DiagnosticOrder order, DiagnosticPollResult p) {
        if (p.getMainStatus() != null) {
            return p.getMainStatus();
        }
        String summary = blankToNull(p.getResultSummary());
        if (TrueNatResultRules.isTrueNat(order.getOrderType()) && summary != null
                && !isInvalidResult(order.getOrderType(), summary, SPUTUM_INVALID_POLLED_RESULT)
                && !isInvalidResult(order.getOrderType(), summary, SPUTUM_INVALID_MANUAL_RESULT)) {
            return DiagnosticOrderStatus.COMPLETED.name();
        }
        return p.getStatus() == null ? null : p.getStatus().name();
    }

    private static boolean sameMainResult(DiagnosticOrder order, DiagnosticResult stored, DiagnosticPollResult polled) {
        return java.util.Objects.equals(stored.getProviderStatus(), mainRowStatus(order, polled))
                && java.util.Objects.equals(stored.getResultSummary(), polled.getResultSummary())
                && java.util.Objects.equals(stored.getTbPresence(), polled.getTbPresence())
                && java.util.Objects.equals(stored.getTbConfidence(), polled.getTbConfidence())
                && (polled.getAssets() == null || polled.getAssets().isEmpty());
    }

    private static boolean sameRifResult(DiagnosticResult stored, DiagnosticPollResult polled) {
        return java.util.Objects.equals(stored.getProviderStatus(), rifStatus(polled))
                && java.util.Objects.equals(stored.getResultSummary(), blankToNull(polled.getDrugResistanceSummary()))
                && java.util.Objects.equals(stored.getDrugResistancePresence(), polled.getDrugResistancePresence());
    }

    private static boolean sameOrderStatus(DiagnosticOrder order, DiagnosticPollResult polled) {
        return polled.getStatus() != null
                && polled.getStatus().name().equals(order.getStatus())
                && java.util.Objects.equals(order.getErrorMessage(), polled.getErrorMessage())
                && (polled.getProviderOrderId() == null
                    || polled.getProviderOrderId().equals(order.getProviderOrderId()));
    }

    private Optional<DiagnosticOrder> findOutstandingOrder(Long orderId) {
        return diagnosticOrderRepo.findById(orderId)
                .filter(o -> !Boolean.TRUE.equals(o.getDeleted()))
                .filter(o -> OUTSTANDING_STATUSES.contains(o.getStatus()));
    }

    private DiagnosticPollResult pollOnceLocked(DiagnosticOrder order) throws Exception {
        // A null pushResponseJson means the order was never actually confirmed as pushed to the
        // vendor (e.g. a stale/legacy row) — polling the vendor for it would be meaningless, so
        // fail it outright instead of burning a vendor call every tick.
        if (order.getPushResponseJson() == null || order.getPushResponseJson().isEmpty()) {
            order.setStatus(DiagnosticOrderStatus.FAILED.name());
            order.setErrorMessage("No push response recorded for this order — cannot poll");
            order.setLastPolledAt(new Timestamp(System.currentTimeMillis()));
            order.setModifiedBy("SYSTEM");
            order.setProcessed("N");
            diagnosticOrderRepo.save(order);
            return null;
        }
        DiagnosticProvider provider = providerFactory.getProvider(order.getProviderCode());
        DiagnosticPollResult result = keepManualWhereVendorEmpty(order, provider.pollResult(order, false));
        // An invalid result (X-ray "AI Invalid ...", MTB or RIF "Error-2") closes the order here, and a retest
        // order is created below; an invalid RIF result can come while the order is still open.
        // A Clinical Specialist retest is marked done by the vendor's first result (before it is saved).
        markRetestsForVendorResult(order, result);
        boolean invalid = closeIfInvalidPolledResult(order, result);
        if (invalid || DiagnosticOrderStatus.COMPLETED.equals(result.getStatus())) {
            // Save as COMPLETED (or CLOSED for an invalid outcome) now, without assets, so a failure
            // fetching/ingesting assets below doesn't also lose the already-confirmed status (see
            // pollSingle's catch).
            processResult(order, result, invalid, "SYSTEM");
            if (invalid) {
                // Before the asset fetch below: if that throws, this CLOSED order is never polled
                // again, so the retest must already exist by then. Created in the camp's current mode;
                // if it can't be created, the order is kept open so the next poll tries again.
                retakeOrKeepRetryable(order, invalidSummary(result));
            } else {
                // Also before the asset fetch, for the same reason.
                pushMtbOrderAfterPositiveXray(order, result.getResultSummary());
            }
            result = provider.pollResult(order, true);
            // Only ingest the documents this time — the result/order fields were already saved above
            // and this second, asset-bearing response carries the same status/summary, so re-saving
            // them again would just be a redundant duplicate write.
            ingestAssets(order, result);
        } else if (order.getManuallyEnteredBy() != null && vendorChangedManualResult(order, result)) {
            // Vendor replaced part of a manual result while the order is still open: rewrite
            // tb_suspected too, since the manual value is already there.
            processResult(order, result, true, "SYSTEM");
        } else {
            processResult(order, result);
        }
        return result;
    }

    // Order whose result was entered by hand and is still being polled (a positive MTB waiting for
    // RIF): the vendor's values replace the manual ones, but a value the vendor doesn't have yet
    // (empty summary while its test runs, no RIF yet) keeps what was entered.
    private DiagnosticPollResult keepManualWhereVendorEmpty(DiagnosticOrder order, DiagnosticPollResult vendor) {
        if (vendor == null || order.getManuallyEnteredBy() == null) {
            return vendor;
        }
        mainResult(order).ifPresent(manual -> {
            if (blankToNull(vendor.getResultSummary()) == null) {
                vendor.setResultSummary(manual.getResultSummary());
                vendor.setTbPresence(manual.getTbPresence());
                vendor.setMainStatus(null);
            }
        });
        // The manual RIF is kept only while the (merged) MTB result still calls for RIF.
        if (!hasRifData(vendor) && !rifNoLongerNeeded(order, vendor.getResultSummary())) {
            rifResult(order).ifPresent(manualRif -> {
                vendor.setDrugResistanceSummary(manualRif.getResultSummary());
                vendor.setDrugResistancePresence(manualRif.getDrugResistancePresence());
                vendor.setDrugResistanceStatus(manualRif.getProviderStatus());
            });
        }
        return vendor;
    }

    private boolean vendorChangedManualResult(DiagnosticOrder order, DiagnosticPollResult merged) {
        String storedSummary = mainResult(order).map(DiagnosticResult::getResultSummary).orElse(null);
        String storedRif = rifResult(order).map(DiagnosticResult::getResultSummary).orElse(null);
        return !java.util.Objects.equals(storedSummary, merged.getResultSummary())
                || !java.util.Objects.equals(storedRif, blankToNull(merged.getDrugResistanceSummary()));
    }

    private DiagnosticOrder findLatestOrder(Long beneficiaryId, String orderType) throws Exception {
        DiagnosticOrderType type = DiagnosticOrderType.fromCode(orderType);
        return diagnosticOrderRepo
                .findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, type.name())
                .orElseThrow(() -> new Exception(
                        "DiagnosticOrder not found for beneficiaryId=" + beneficiaryId + ", orderType=" + orderType));
    }

    // Resolves a specific order by visitCode when given (retest disambiguation), otherwise
    // falls back to "latest" - matching the pre-multi-order default callers already rely on.
    private DiagnosticOrder resolveOrder(Long beneficiaryId, String orderType, Long visitCode) throws Exception {
        if (visitCode == null) {
            return findLatestOrder(beneficiaryId, orderType);
        }
        DiagnosticOrderType type = DiagnosticOrderType.fromCode(orderType);
        return diagnosticOrderRepo.findFirstByBeneficiaryIdAndVisitCodeAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, visitCode, type.name())
                .orElseThrow(() -> new Exception("DiagnosticOrder not found for beneficiaryId=" + beneficiaryId
                        + ", visitCode=" + visitCode + ", orderType=" + orderType));
    }

    @Override
    public DiagnosticOrderResultDto triggerManualPoll(Long beneficiaryId, String orderType, Long visitCode) throws Exception {
        if (!diagnosticPollSettings.isPollEnabled()) {
            throw new IllegalStateException("Diagnostic polling is disabled on this server (is.central.server=true)");
        }
        // Locked, and the order read inside the lock, so this can't interleave with a manual entry or a
        // scheduler poll for the same beneficiary and save over what they just wrote.
        return withBeneficiaryLock(beneficiaryId, () -> {
            DiagnosticOrder order = resolveOrder(beneficiaryId, orderType, visitCode);
            if (DiagnosticOrderStatus.MANUAL_ENTRY.name().equals(order.getStatus())) {
                throw new IllegalStateException("Cannot poll a MANUAL_ENTRY order — no vendor is involved, "
                        + "submit the result via manualResult instead");
            }
            if (order.getManuallyEnteredBy() != null) {
                throw new IllegalStateException("Cannot poll this order: its result was entered manually by "
                        + order.getManuallyEnteredBy() + " and a vendor poll would overwrite it");
            }
            if (isManualModeOrder(order)) {
                throw new IllegalStateException("Cannot poll this order: it is a government (manual) order, no vendor "
                        + "is involved — submit the result via manualResult instead");
            }
            DiagnosticProvider provider = providerFactory.getProvider(order.getProviderCode());
            boolean wasCompleted = DiagnosticOrderStatus.COMPLETED.name().equals(order.getStatus());
            DiagnosticPollResult pollResult = provider.pollResult(order, true);
            markRetestsForVendorResult(order, pollResult);
            boolean invalid = closeIfInvalidPolledResult(order, pollResult);
            DiagnosticOrderResultDto dto = processResult(order, pollResult, invalid, "SYSTEM");
            // Same follow-up as the scheduled poll: an X-ray this call completes as TB Presumptive / Abnormal gets
            // its MTB order. Only on the transition to COMPLETED — the scheduler skips a completed order,
            // so this is the only chance; re-polling an already completed X-ray creates nothing.
            if (!wasCompleted && DiagnosticOrderStatus.COMPLETED.name().equals(order.getStatus())) {
                pushMtbOrderAfterPositiveXray(order, pollResult.getResultSummary());
            } else if (invalid) {
                // An invalid result this call closes ("AI Invalid ..." X-ray, "Error-2" MTB/RIF) is retaken.
                retakeOrKeepRetryable(order, invalidSummary(pollResult));
            }
            return dto;
        });
    }

    @Override
    public DiagnosticOrder retryPoll(Long beneficiaryId, String orderType, Long visitCode) throws Exception {
        // Locked so the terminal-status check and the reset to PENDING can't straddle a manual entry
        // that completes the order in between (which would reopen it for polling).
        return withBeneficiaryLock(beneficiaryId, () -> retryPollLocked(beneficiaryId, orderType, visitCode));
    }

    private DiagnosticOrder retryPollLocked(Long beneficiaryId, String orderType, Long visitCode) throws Exception {
        DiagnosticOrder order = resolveOrder(beneficiaryId, orderType, visitCode);
        String status = order.getStatus();

        if (DiagnosticOrderStatus.COMPLETED.name().equals(status)
                || DiagnosticOrderStatus.CLOSED.name().equals(status)) {
            throw new IllegalStateException("Cannot retry polling for order in terminal status " + status
                    + " — create a new order instead");
        }
        if (DiagnosticOrderStatus.MANUAL_ENTRY.name().equals(status)) {
            throw new IllegalStateException("Cannot retry polling for a MANUAL_ENTRY order — no vendor is involved, "
                    + "submit the result via manualResult instead");
        }

        // retriedAt is kept as an audit timestamp only — the scheduler no longer uses it to anchor a
        // poll window; a retried order is simply picked up on the next regular tick like any other
        // PENDING order (see DiagnosticPollSchedulerService).
        order.setRetriedAt(new Timestamp(System.currentTimeMillis()));
        order.setStatus(DiagnosticOrderStatus.PENDING.name());
        order.setErrorMessage(null);
        order.setProcessed("N");
        return diagnosticOrderRepo.save(order);
    }

    @Override
    public DiagnosticOrder getOrder(Long beneficiaryId, String orderType, Long visitCode) throws Exception {
        return resolveOrder(beneficiaryId, orderType, visitCode);
    }

    @Override
    public List<DiagnosticOrder> getOrdersByBeneficiaryId(Long beneficiaryId) throws Exception {
        return diagnosticOrderRepo.findByBeneficiaryId(beneficiaryId);
    }

    @Override
    public DiagnosticOrderResultDto getOrderResult(Long beneficiaryId, String orderType, Long visitCode) {
        Optional<DiagnosticOrder> orderOpt = visitCode != null
                ? diagnosticOrderRepo.findFirstByBeneficiaryIdAndVisitCodeAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, visitCode, orderType)
                : diagnosticOrderRepo.findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, orderType);
        if (orderOpt.isEmpty()) {
            return notFoundResult(beneficiaryId, orderType, visitCode);
        }

        DiagnosticOrder order = orderOpt.get();
        DiagnosticOrderResultDto dto = toResultDto(order);
        applyResults(dto, mainResult(order).orElse(null), rifResult(order).orElse(null));
        return dto;
    }

    private static DiagnosticOrderResultDto notFoundResult(Long beneficiaryId, String orderType, Long visitCode) {
        DiagnosticOrderResultDto dto = new DiagnosticOrderResultDto();
        dto.setBeneficiaryId(beneficiaryId);
        dto.setVisitCode(visitCode);
        dto.setOrderType(orderType);
        dto.setStatus("NOT_FOUND");
        return dto;
    }

    // results = the order's own test row first, then its MDR_RIF row; missing rows are left out.
    private static void applyResults(DiagnosticOrderResultDto dto, DiagnosticResult main, DiagnosticResult rif) {
        List<DiagnosticResultItemDto> items = new ArrayList<>();
        if (main != null) items.add(toResultItem(main));
        if (rif != null) items.add(toResultItem(rif));
        dto.setResults(items);
    }

    private static DiagnosticResultItemDto toResultItem(DiagnosticResult row) {
        DiagnosticResultItemDto item = new DiagnosticResultItemDto();
        item.setResultType(row.getResultType());
        item.setProviderStatus(row.getProviderStatus());
        item.setResultSummary(row.getResultSummary());
        item.setTbPresence(row.getTbPresence());
        item.setTbConfidence(row.getTbConfidence());
        item.setDrugResistancePresence(row.getDrugResistancePresence());
        item.setDeviceId(row.getDeviceId());
        return item;
    }

    private static void applyReasonToClose(DiagnosticOrderResultDto dto, DiagnosticOrder order) {
        dto.setReasonToCloseXray(order.getReasonToCloseXray());
        dto.setReasonToCloseMTB(order.getReasonToCloseMTB());
        dto.setReasonToCloseMDRRIF(order.getReasonToCloseMDRRIF());
    }

    @Override
    public java.util.Map<Long, java.util.Map<String, Object>> getOrderRecordsByIds(java.util.Collection<Long> ids) {
        java.util.Map<Long, java.util.Map<String, Object>> out = new java.util.LinkedHashMap<>();
        for (DiagnosticOrder order : diagnosticOrderRepo.findAllById(ids)) {
            if (Boolean.TRUE.equals(order.getDeleted())) continue;
            DiagnosticOrderResultDto dto = toResultDto(order);
            applyResults(dto, mainResult(order).orElse(null), rifResult(order).orElse(null));
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", order.getId());
            m.put("beneficiaryId", order.getBeneficiaryId());
            m.put("visitCode", order.getVisitCode());
            m.put("createdDate", order.getCreatedDate());
            m.put("externalOrderId", dto.getExternalOrderId());
            m.put("orderType", dto.getOrderType());
            m.put("status", dto.getStatus());
            m.put("errorMessage", dto.getErrorMessage());
            m.put("reasonToCloseXray", dto.getReasonToCloseXray());
            m.put("reasonToCloseMTB", dto.getReasonToCloseMTB());
            m.put("reasonToCloseMDRRIF", dto.getReasonToCloseMDRRIF());
            m.put("results", dto.getResults());
            out.put(order.getId(), m);
        }
        return out;
    }

    private DiagnosticOrderResultDto toResultDto(DiagnosticOrder order) {
        DiagnosticOrderResultDto dto = new DiagnosticOrderResultDto();
        dto.setId(order.getId());
        dto.setBeneficiaryId(order.getBeneficiaryId());
        dto.setVisitCode(order.getVisitCode());
        dto.setExternalOrderId(order.getExternalOrderId());
        dto.setOrderType(order.getOrderType());
        dto.setStatus(order.getStatus());
        dto.setErrorMessage(order.getErrorMessage());
        applyReasonToClose(dto, order);
        return dto;
    }

    @Override
    public DiagnosticOrderStatusSummaryDto getOrderStatusSummary(String orderType, Integer villageId,
                                                                 Integer providerServiceMapId) {
        DiagnosticOrderType type = DiagnosticOrderType.fromCode(orderType);
        List<Long> awaitingProviderResult = new ArrayList<>();
        List<Long> completed = new ArrayList<>();
        List<Long> failed = new ArrayList<>();
        List<Long> closed = new ArrayList<>();
        List<Long> awaitingManualEntry = new ArrayList<>();
        List<Long> invalid = new ArrayList<>();
        // One query instead of one per bucket; buckets are the same status groups the per-bucket
        // queries used (matched case-insensitively, like the database comparison was).
        for (Object[] row : diagnosticOrderRepo.findLatestOrderStatusByBeneficiary(type.name(), villageId, providerServiceMapId)) {
            Long beneficiaryId = row[0] != null ? ((Number) row[0]).longValue() : null;
            String status = row[1] != null ? row[1].toString().toUpperCase(java.util.Locale.ROOT) : "";
            switch (status) {
                case "PENDING", "IN_PROGRESS" -> awaitingProviderResult.add(beneficiaryId);
                case "COMPLETED" -> completed.add(beneficiaryId);
                case "FAILED" -> failed.add(beneficiaryId);
                case "CLOSED", "CANCELLED", "EXPIRED", "REFUSED" -> closed.add(beneficiaryId);
                case "MANUAL_ENTRY" -> awaitingManualEntry.add(beneficiaryId);
                case "INVALID" -> invalid.add(beneficiaryId);
                default -> { }
            }
        }
        return new DiagnosticOrderStatusSummaryDto(awaitingProviderResult, completed, failed, closed, awaitingManualEntry, invalid);
    }

    @Override
    public VendorHealthDto checkVendorHealth(String orderType) throws Exception {
        DiagnosticOrderType type = DiagnosticOrderType.fromCode(orderType);
        String providerCode = providerFactory.getProviderCodeForOrderType(type);
        boolean isDeviceIntegrated = DiagnosticProviderFactory.isVendor(providerCode);
        boolean isConnected = false;
        if (isDeviceIntegrated) {
            try {
                isConnected = providerFactory.getProvider(providerCode).checkHealth(type);
            } catch (Exception e) {
                logger.warn("Vendor health check failed for providerCode={}, orderType={}: {}",
                        providerCode, orderType, e.getMessage());
            }
        }
        return new VendorHealthDto(isConnected, isDeviceIntegrated);
    }

    @Override
    public DiagnosticOrderResultDto submitManualResult(ManualDiagnosticResultRequestDto request, String jwtToken)
            throws Exception {
        boolean hasResult = (request.getResultSummary() != null && !request.getResultSummary().isBlank())
                || (request.getMdrRifResult() != null && !request.getMdrRifResult().isBlank());
        DiagnosticOrderType orderType = DiagnosticOrderType.fromCode(request.getOrderType());
        CloseReason close = resolveCloseReason(orderType, request.getReasonToCloseXray(),
                request.getReasonToCloseMTB(), request.getReasonToCloseRif());
        if (hasResult == (close != null)) {
            throw new IllegalArgumentException("Provide either a result (resultSummary and/or mdrRifResult) or "
                    + "one reasonToClose (reasonToCloseXray / reasonToCloseMTB / reasonToCloseRif), not both");
        }

        String actingUserName = resolveActingUserName(jwtToken);

        DiagnosticOrderResultDto dto;
        if (close != null) {
            DiagnosticOrder closed = closeOrderManually(request.getBeneficiaryId(), orderType, close, actingUserName);
            dto = toResultDto(closed);
            applyResults(dto, mainResult(closed).orElse(null), rifResult(closed).orElse(null));
        } else {
            long[] retestsUpTo = new long[1];
            dto = withBeneficiaryLock(request.getBeneficiaryId(), () -> {
                // Read before the result is saved: only retests already on the camp then are resolved by it.
                retestsUpTo[0] = retestRequestService.latestRequestKey();
                return submitManualResultLocked(request, actingUserName);
            });
            // Only a submitted result resolves a retest; closing an order without one leaves it pending.
            markRetestsSubmitted(request.getBeneficiaryId(), orderType.name(), actingUserName, retestsUpTo[0]);
        }
        return dto;
    }

    // A result was submitted for this beneficiary: a Clinical Specialist retest of it (if any) is done on
    // the camp, so it leaves the retest list and the changes feed tells the app to delete it. The result is
    // already saved and stays saved. If the marking fails the call fails, so the app sends the same result
    // again: submitManualResultLocked accepts that repeat (repeatOfRecentManualResult) without saving
    // anything, and the marking runs again (it marks all or nothing).
    private void markRetestsSubmitted(Long beneficiaryId, String orderType, String actingUserName, long upToKey) {
        try {
            List<Long> marked = retestRequestService.markSubmitted(beneficiaryId, orderType, actingUserName, upToKey);
            if (!marked.isEmpty()) {
                logger.info("Retest(s) {} marked submitted: beneficiaryId={}, orderType={}", marked, beneficiaryId,
                        orderType);
            }
        } catch (Exception e) {
            logger.error("Could not mark retest submitted for beneficiaryId={}, orderType={}: {}", beneficiaryId,
                    orderType, e.getMessage(), e);
            throw new IllegalStateException("The result was saved, but the Clinical Specialist retest could not be "
                    + "marked done (" + e.getMessage() + ") — send the same result again to finish", e);
        }
    }

    // How long after a manual result is saved sending the same result again counts as a retry of that
    // submission (see markRetestsSubmitted) rather than a second result for a finished order.
    private static final long MANUAL_RESULT_RETRY_WINDOW_MS = 30 * 60 * 1000L;

    // The request repeats the manual result this COMPLETED / CLOSED order got shortly before: the stored
    // result, unchanged, else empty. Nothing is saved; a different or older result is still rejected.
    private Optional<DiagnosticOrderResultDto> repeatOfRecentManualResult(DiagnosticOrder order,
                                                                          ManualDiagnosticResultRequestDto request) {
        if (order.getManuallyEnteredBy() == null) {
            return Optional.empty();
        }
        String mtb = blankToNull(request.getResultSummary());
        String rif = blankToNull(request.getMdrRifResult());
        DiagnosticResult main = mainResult(order).orElse(null);
        DiagnosticResult rifRow = rifResult(order).orElse(null);
        if ((mtb == null && rif == null) || (mtb != null && !savedRecently(main, mtb))
                || (rif != null && !savedRecently(rifRow, rif))) {
            return Optional.empty();
        }
        logger.info("Same manual result sent again for orderId={} (beneficiaryId={}, orderType={}): returning the "
                + "stored result", order.getId(), order.getBeneficiaryId(), order.getOrderType());
        DiagnosticOrderResultDto dto = toResultDto(order);
        applyResults(dto, main, rifRow);
        return Optional.of(dto);
    }

    private static boolean savedRecently(DiagnosticResult row, String value) {
        return row != null && row.getResultSummary() != null
                && value.equalsIgnoreCase(row.getResultSummary().trim())
                && row.getLastModDate() != null
                && System.currentTimeMillis() - row.getLastModDate().getTime() <= MANUAL_RESULT_RETRY_WINDOW_MS;
    }

    private DiagnosticOrderResultDto submitManualResultLocked(ManualDiagnosticResultRequestDto request,
                                                              String actingUserName) throws Exception {
        DiagnosticOrder order = findLatestOrder(request.getBeneficiaryId(), request.getOrderType());
        if (DiagnosticOrderStatus.COMPLETED.name().equals(order.getStatus())
                || DiagnosticOrderStatus.CLOSED.name().equals(order.getStatus())) {
            // A retry of the submission that just finished this order (its retest marking failed).
            Optional<DiagnosticOrderResultDto> repeat = repeatOfRecentManualResult(order, request);
            if (repeat.isPresent()) {
                return repeat.get();
            }
        }
        if (DiagnosticOrderStatus.COMPLETED.name().equals(order.getStatus())) {
            throw new IllegalStateException("Cannot submit manual result: order is already COMPLETED (beneficiaryId="
                    + request.getBeneficiaryId() + ", orderType=" + request.getOrderType() + ")");
        }
        // A CLOSED order is final too (a test not done, or an invalid result; one closed with a reason
        // was also cancelled on the vendor). Reopening it would leave a result next to the reason the
        // test wasn't done. To test again, push a new order — a push never reuses a CLOSED order.
        if (DiagnosticOrderStatus.CLOSED.name().equals(order.getStatus())) {
            throw new IllegalStateException("Cannot submit manual result: order is CLOSED (beneficiaryId="
                    + request.getBeneficiaryId() + ", orderType=" + request.getOrderType()
                    + ") — push a new order to test again");
        }
        String mtbSummary = blankToNull(request.getResultSummary());
        String mdrRifResult = blankToNull(request.getMdrRifResult());
        boolean trueNat = TrueNatResultRules.isTrueNat(order.getOrderType());
        if (mdrRifResult != null && !trueNat) {
            throw new IllegalArgumentException("mdrRifResult only applies to MTB/MTB_PLUS orders, not "
                    + order.getOrderType());
        }
        if (mtbSummary == null) {
            // RIF entered on its own: the MTB result must already be stored, and positive.
            mtbSummary = mainResult(order).map(DiagnosticResult::getResultSummary).orElse(null);
            if (mtbSummary == null) {
                throw new IllegalStateException("Cannot submit mdrRifResult: no MTB result stored yet for this order "
                        + "(beneficiaryId=" + request.getBeneficiaryId() + ") — send resultSummary first or with it");
            }
        }
        if (mdrRifResult != null && !TrueNatResultRules.needsMdrRif(mtbSummary)) {
            throw new IllegalArgumentException("mdrRifResult is only run on a positive MTB result; MTB result is '"
                    + mtbSummary + "'");
        }
        order.setManuallyEnteredBy(actingUserName);
        // Same rules as the vendor poll: an invalid test outcome is recorded like a normal result but
        // CLOSES the order; a positive MTB leaves the order open until its MDR RIF result is in.
        // While open, an order the vendor received stays PENDING so the poll keeps running and brings
        // the vendor's MTB/RIF result and reports (its values replace these where they differ); an
        // order with no vendor stays MANUAL_ENTRY, waiting for mdrRifResult or reasonToCloseRif.
        // An invalid RIF result entered by hand is handled like an invalid MTB result entered by hand:
        // the order is CLOSED (the MTB row keeps its result, the RIF row records the invalid value).
        boolean invalidRif = isInvalidRifResult(mdrRifResult);
        DiagnosticOrderStatus status;
        if (isInvalidResult(order.getOrderType(), mtbSummary, SPUTUM_INVALID_MANUAL_RESULT)
                || isInvalidResult(order.getOrderType(), mtbSummary, SPUTUM_INVALID_POLLED_RESULT) || invalidRif) {
            status = DiagnosticOrderStatus.CLOSED;
        } else if (trueNat && mdrRifResult == null && TrueNatResultRules.needsMdrRif(mtbSummary)) {
            status = order.getProviderOrderId() != null ? DiagnosticOrderStatus.PENDING : DiagnosticOrderStatus.MANUAL_ENTRY;
        } else {
            status = DiagnosticOrderStatus.COMPLETED;
        }
        // tbPresence as the vendor poll derives it: X-ray -> only "TB Presumptive" on a completed result
        // is positive; TrueNat -> from the MTB result.
        Boolean tbPresence = trueNat
                ? TrueNatResultRules.classifyTbPresence(order.getOrderType(), mtbSummary)
                : (status == DiagnosticOrderStatus.COMPLETED ? XRAY_TB_PRESUMPTIVE.equalsIgnoreCase(mtbSummary) : null);
        DiagnosticPollResult pollResult = new DiagnosticPollResult(
                status, null, mtbSummary, null, null, null, tbPresence, null,
                TrueNatResultRules.classifyDrugResistance(mdrRifResult), mdrRifResult,
                invalidRif ? DiagnosticOrderStatus.CLOSED.name() : null);
        DiagnosticOrderResultDto dto = processResult(order, pollResult, true, actingUserName);
        // Same follow-up as a fetched result: a completed X-ray entered as TB Presumptive / Abnormal gets its
        // MTB order (an MTB order the app already placed is reused, not duplicated). If the vendor's real
        // result later differs, the document back-fill places or cancels it (followUpCorrectedXray).
        if (status == DiagnosticOrderStatus.COMPLETED) {
            pushMtbOrderAfterPositiveXray(order, mtbSummary);
        } else if (status == DiagnosticOrderStatus.CLOSED) {
            // An invalid result entered by hand ("AI Invalid ..." X-ray, "Invalid/Error" / "Error-2" MTB or RIF) is
            // retaken: a new order of the same type is created. Nothing polls this order to retry a failure, so
            // the user is told: the result stays saved (CLOSED) and a new order can be pushed from the app.
            if (!pushRetakeAfterInvalid(order, invalidRif ? mdrRifResult : mtbSummary)) {
                throw new IllegalStateException("The " + order.getOrderType() + " result was saved, but its retest order "
                        + "could not be created. Push a new " + order.getOrderType() + " order for this beneficiary.");
            }
        }
        return dto;
    }

    private record CloseReason(DiagnosticCloseStage stage, String reason) {
    }

    // At most one reasonToClose* may be sent, and it must fit the order type: Xray for XRAY_CHEST,
    // MTB/Rif for MTB and MTB_PLUS. Null when none was sent.
    private static CloseReason resolveCloseReason(DiagnosticOrderType orderType, String xray, String mtb, String rif) {
        List<CloseReason> given = new ArrayList<>();
        if (blankToNull(xray) != null) given.add(new CloseReason(DiagnosticCloseStage.XRAY, xray.trim()));
        if (blankToNull(mtb) != null) given.add(new CloseReason(DiagnosticCloseStage.MTB, mtb.trim()));
        if (blankToNull(rif) != null) given.add(new CloseReason(DiagnosticCloseStage.RIF, rif.trim()));
        if (given.isEmpty()) {
            return null;
        }
        if (given.size() > 1) {
            throw new IllegalArgumentException("Send only one of reasonToCloseXray, reasonToCloseMTB, reasonToCloseRif");
        }
        CloseReason close = given.get(0);
        boolean xrayOrder = orderType == DiagnosticOrderType.XRAY_CHEST;
        if (xrayOrder != (close.stage() == DiagnosticCloseStage.XRAY)) {
            throw new IllegalArgumentException(xrayOrder
                    ? "XRAY_CHEST orders are closed with reasonToCloseXray"
                    : orderType.name() + " orders are closed with reasonToCloseMTB or reasonToCloseRif");
        }
        return close;
    }

    // Stage for a close with no explicit choice (the daily expiry): RIF when a TrueNat order's MTB
    // result is in and positive, otherwise the order's own test.
    private DiagnosticCloseStage stageOf(DiagnosticOrder order) {
        if (DiagnosticOrderType.XRAY_CHEST.name().equals(order.getOrderType())) {
            return DiagnosticCloseStage.XRAY;
        }
        boolean mtbPositive = mainResult(order)
                .map(r -> TrueNatResultRules.needsMdrRif(r.getResultSummary()))
                .orElse(false);
        return mtbPositive ? DiagnosticCloseStage.RIF : DiagnosticCloseStage.MTB;
    }

    // reasonToCloseRif: the beneficiary's latest order of this type has a positive MTB result and is
    // still waiting for MDR RIF. That same order is CLOSED with reason_to_close_mdrrif; its MTB result
    // stays and is written back to tb_suspected like a finished result. Caller holds the beneficiary lock.
    private DiagnosticOrder closeRifStageLocked(Long beneficiaryId, DiagnosticOrderType orderType, String reason,
                                                String actingUserId) throws Exception {
        DiagnosticOrder order = diagnosticOrderRepo
                .findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(beneficiaryId, orderType.name())
                .orElseThrow(() -> new IllegalStateException("No " + orderType.name()
                        + " order found for beneficiaryId=" + beneficiaryId + " to close the MDR RIF test on"));
        String mtbSummary = mainResult(order).map(DiagnosticResult::getResultSummary).orElse(null);
        boolean awaitingRif = Set.of(DiagnosticOrderStatus.PENDING.name(), DiagnosticOrderStatus.IN_PROGRESS.name(),
                DiagnosticOrderStatus.MANUAL_ENTRY.name(), DiagnosticOrderStatus.INVALID.name()).contains(order.getStatus());
        if (!awaitingRif || !TrueNatResultRules.needsMdrRif(mtbSummary)) {
            throw new IllegalStateException("reasonToCloseRif needs the latest " + orderType.name() + " order to have a "
                    + "positive MTB result and still be waiting for MDR RIF (status=" + order.getStatus()
                    + ", MTB result=" + mtbSummary + "); use reasonToCloseMTB to close the MTB test instead");
        }
        order.setReasonToClose(DiagnosticCloseStage.RIF, reason);
        order.setManuallyEnteredBy(actingUserId);
        // RIF didn't take place: only reason_to_close_mdrrif (set above) records it — no MDR_RIF result
        // row is created. The MTB row keeps its result.
        DiagnosticPollResult pollResult = new DiagnosticPollResult(DiagnosticOrderStatus.CLOSED, null, mtbSummary,
                null, null, null, TrueNatResultRules.classifyTbPresence(order.getOrderType(), mtbSummary), null,
                null, null);
        processResult(order, pollResult, true, actingUserId);
        notifyProviderOrderClosed(order, reason);
        return order;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    // isInvalidResult goes by order type, so it can't judge a RIF value: an invalid RIF result is the
    // manual "Invalid/Error" or the vendor's "Error-2 ..." (isSputumInvalid, the same as for MTB). Its
    // sputumInvalidResult argument is no longer used: an MTB result is invalid with either value.
    private static boolean isInvalidRifResult(String rifResult) {
        return isSputumInvalid(rifResult);
    }

    // An invalid MTB or RIF run: the vendor's "Error-2" (any text starting with it, e.g. "Error-2 ...") or the
    // manual "Invalid/Error"; case ignored.
    private static boolean isSputumInvalid(String result) {
        String r = blankToNull(result);
        return r != null && (SPUTUM_INVALID_MANUAL_RESULT.equalsIgnoreCase(r)
                || r.toLowerCase(java.util.Locale.ROOT).startsWith(SPUTUM_INVALID_POLLED_RESULT.toLowerCase(java.util.Locale.ROOT)));
    }

    private static boolean isInvalidResult(String orderTypeCode, String resultSummary, String sputumInvalidResult) {
        if (resultSummary == null) {
            return false;
        }
        String summary = resultSummary.trim();
        DiagnosticOrderType type = DiagnosticOrderType.fromCode(orderTypeCode);
        if (type == DiagnosticOrderType.XRAY_CHEST) {
            return isXrayInvalid(summary);
        }
        if (type == DiagnosticOrderType.MTB || type == DiagnosticOrderType.MTB_PLUS) {
            return isSputumInvalid(summary);
        }
        return false;
    }

    // An X-ray the vendor reports as TB Presumptive or Abnormal (any summary starting "Abnormal", e.g.
    // "Abnormal but not TB Presumptive") is followed by an MTB order for the same patient, created through
    // createAndPushOrderLocked exactly like a push from the app: same visit lookup, dedup (an MTB order the
    // app already pushed is returned, not duplicated) and vendor routing (MANUAL_ENTRY when MTB has no
    // vendor). Callers only pass a completed X-ray's summary. tbPresence is not used: it stays true for
    // TB Presumptive only. The caller already holds the beneficiary lock. Never throws — a failure here
    // must not undo the saved X-ray result.
    private void pushMtbOrderAfterPositiveXray(DiagnosticOrder xray, String xraySummary) {
        if (!DiagnosticOrderType.XRAY_CHEST.name().equals(xray.getOrderType()) || !xrayNeedsMtb(xraySummary)) {
            return;
        }
        try {
            // One follow-up per X-ray: if its MTB order already exists, in any status, it is left as it is.
            // In particular one the user CLOSED stays closed when the document back-fill confirms the result
            // (createAndPushOrderLocked never reuses a CLOSED order, so it would create a new one).
            Optional<DiagnosticOrder> existing = mtbFollowUpOf(xray);
            if (existing.isPresent()) {
                logger.info("MTB order after '{}' X-ray not created: xrayOrderId={} already has mtbOrderId={} (status={})",
                        xraySummary, xray.getId(), existing.get().getId(), existing.get().getStatus());
                return;
            }
            DiagnosticOrder mtb = createAndPushOrderLocked(followUpRequest(xray, DiagnosticOrderType.MTB), "SYSTEM", true);
            logger.info("MTB order after '{}' X-ray: xrayOrderId={}, mtbOrderId={}, externalOrderId={}, status={}",
                    xraySummary, xray.getId(), mtb.getId(), mtb.getExternalOrderId(), mtb.getStatus());
        } catch (Exception e) {
            logger.error("Failed to create MTB order after '{}' X-ray, xrayOrderId={}: {}",
                    xraySummary, xray.getId(), e.getMessage());
        }
    }

    // The MTB order that follows this X-ray: the beneficiary's latest MTB order created on/after the X-ray
    // order, in any status (also CLOSED: a follow-up the user closed is still this X-ray's follow-up).
    private Optional<DiagnosticOrder> mtbFollowUpOf(DiagnosticOrder xray) {
        if (xray.getCreatedDate() == null) return Optional.empty();
        return diagnosticOrderRepo
                .findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(
                        xray.getBeneficiaryId(), DiagnosticOrderType.MTB.name())
                .filter(mtb -> mtb.getCreatedDate() != null && !mtb.getCreatedDate().before(xray.getCreatedDate()));
    }

    // An invalid test, entered by hand or fetched (manual result, manual poll, document back-fill), is retaken:
    // its order is CLOSED as before, and a new order of the same type is created through
    // createAndPushOrderLocked like a push from the app, so it follows the camp's current mode for that device
    // (EMRLITE -> pushed, MANUAL -> MANUAL_ENTRY). Invalid results:
    //   X-ray        "AI Invalid ..."
    //   MTB/MTB_PLUS "Error-2 ..." (vendor) or "Invalid/Error" (manual), as the MTB or as the RIF result (an
    //                invalid RIF is retested with a new MTB order: RIF is run on the MTB order's sample)
    // Callers only call it for an order they just CLOSED for an invalid result; summary is only logged.
    // One retake per invalid order: if an order of that type was created after this one, in any status (also one
    // the user closed), nothing is created. Returns false only when the retake could not be created (the
    // caller keeps the work retryable); true when it was created or isn't needed.
    // The caller holds the beneficiary lock. Never throws: the saved invalid result must stand.
    private boolean pushRetakeAfterInvalid(DiagnosticOrder invalid, String summary) {
        if (!DiagnosticOrderStatus.CLOSED.name().equals(invalid.getStatus())) {
            return true;
        }
        DiagnosticOrderType type = DiagnosticOrderType.fromCode(invalid.getOrderType());
        try {
            Optional<DiagnosticOrder> newer = diagnosticOrderRepo
                    .findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(
                            invalid.getBeneficiaryId(), type.name())
                    .filter(o -> !o.getId().equals(invalid.getId()) && o.getCreatedDate() != null
                            && invalid.getCreatedDate() != null && o.getCreatedDate().after(invalid.getCreatedDate()));
            if (newer.isPresent()) {
                logger.info("{} retake after '{}' not created: orderId={} already has a newer {} orderId={} (status={})",
                        type, summary, invalid.getId(), type, newer.get().getId(), newer.get().getStatus());
                return true;
            }
            DiagnosticOrder retake = createAndPushOrderLocked(followUpRequest(invalid, type), "SYSTEM", true);
            logger.info("{} retake after '{}': invalidOrderId={}, retakeOrderId={}, externalOrderId={}, status={}",
                    type, summary, invalid.getId(), retake.getId(), retake.getExternalOrderId(), retake.getStatus());
            return true;
        } catch (Exception e) {
            logger.error("Failed to create {} retake after '{}', orderId={}: {}",
                    type, summary, invalid.getId(), e.getMessage());
            return false;
        }
    }

    // A vendor order just CLOSED for an invalid result gets its retake; if that fails (e.g. a DB error), the
    // order is put back in a status its scheduler polls (TrueNat INVALID, X-ray PENDING), with the invalid result
    // kept. The next poll returns the same invalid result, closes the order again and retries the retake, so a
    // transient failure doesn't lose it. The caller holds the beneficiary lock.
    private void retakeOrKeepRetryable(DiagnosticOrder order, String summary) {
        if (pushRetakeAfterInvalid(order, summary)) return;
        DiagnosticOrderStatus retry = TrueNatResultRules.isTrueNat(order.getOrderType())
                ? DiagnosticOrderStatus.INVALID : DiagnosticOrderStatus.PENDING;
        try {
            order.setStatus(retry.name());
            order.setErrorMessage("Invalid result '" + summary + "': retest order not created yet, retried on the next poll");
            order.setModifiedBy("SYSTEM");
            order.setProcessed("N");
            diagnosticOrderRepo.save(order);
            logger.warn("Retake for orderId={} not created: kept {} so the next poll retries it", order.getId(), retry);
        } catch (Exception e) {
            logger.error("Could not keep orderId={} open for a retake retry: {}", order.getId(), e.getMessage());
        }
    }

    // An order request for the same patient as this order (beneficiary, event, patient details).
    private static DiagnosticOrderRequestDto followUpRequest(DiagnosticOrder from, DiagnosticOrderType orderType) {
        DiagnosticOrderRequestDto request = new DiagnosticOrderRequestDto();
        request.setBeneficiaryId(from.getBeneficiaryId());
        request.setOrderType(orderType.name());
        request.setOrderEvent(from.getOrderEvent());
        DiagnosticOrderRequestDto.PatientDto patient = new DiagnosticOrderRequestDto.PatientDto();
        patient.setFirstName(from.getPatientFirstName());
        patient.setLastName(from.getPatientLastName());
        patient.setDateOfBirth(from.getPatientDateOfBirth());
        patient.setSex(from.getPatientSex());
        request.setPatient(patient);
        return request;
    }

    private static boolean isXrayInvalid(String summary) {
        String s = blankToNull(summary);
        return s != null && s.toLowerCase(java.util.Locale.ROOT).startsWith(XRAY_INVALID_PREFIX.toLowerCase(java.util.Locale.ROOT));
    }

    // X-ray results that call for a sputum (MTB) test: TB Presumptive, or any Abnormal result.
    private static boolean xrayNeedsMtb(String summary) {
        String s = blankToNull(summary);
        return s != null && (XRAY_TB_PRESUMPTIVE.equalsIgnoreCase(s)
                || s.toLowerCase(java.util.Locale.ROOT).startsWith("abnormal"));
    }

    // A vendor poll with an invalid outcome is downgraded to CLOSED in place, and the caller creates a retest:
    //   X-ray        COMPLETED with "AI Invalid ..."
    //   MTB/MTB_PLUS COMPLETED with an MTB "Error-2 ...", or an RIF "Error-2 ..." in any open status (RIF can
    //                fail after a positive MTB while the order is still open)
    // A test the vendor reports FAILED is not invalid: the order stays FAILED, as the vendor reported it.
    // "Indeterminate" is a real RIF result, not an error. Returns true when it closed the result, so the
    // caller still writes it back to tb_suspected.
    private static boolean closeIfInvalidPolledResult(DiagnosticOrder order, DiagnosticPollResult result) {
        if (result == null || result.getStatus() == null || DiagnosticOrderStatus.FAILED.equals(result.getStatus())) {
            return false;
        }
        if (isInvalidPollResult(order, result)) {
            result.setStatus(DiagnosticOrderStatus.CLOSED);
            return true;
        }
        return false;
    }

    private static boolean isInvalidPollResult(DiagnosticOrder order, DiagnosticPollResult result) {
        boolean completed = DiagnosticOrderStatus.COMPLETED.equals(result.getStatus());
        if (completed && isInvalidResult(order.getOrderType(), result.getResultSummary(), SPUTUM_INVALID_POLLED_RESULT)) {
            return true;
        }
        return TrueNatResultRules.isTrueNat(order.getOrderType()) && isSputumInvalid(result.getDrugResistanceSummary());
    }

    // The invalid value that closed a poll result (for logs): the main result if invalid, else the RIF result.
    private static String invalidSummary(DiagnosticPollResult result) {
        String main = result.getResultSummary();
        return isSputumInvalid(main) || isXrayInvalid(main) ? main : result.getDrugResistanceSummary();
    }
}
