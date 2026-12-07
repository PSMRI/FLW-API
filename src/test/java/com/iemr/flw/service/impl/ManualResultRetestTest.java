package com.iemr.flw.service.impl;

import com.iemr.flw.domain.iemr.DiagnosticOrder;
import com.iemr.flw.dto.ManualDiagnosticResultRequestDto;
import com.iemr.flw.repo.iemr.DiagnosticOrderRepo;
import com.iemr.flw.service.RetestRequestService;
import com.iemr.flw.utils.JwtUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** manualResult: only a submitted result resolves a Clinical Specialist retest; a close without one does not. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ManualResultRetestTest {

    @Mock DiagnosticOrderRepo diagnosticOrderRepo;
    @Mock RetestRequestService retestRequestService;
    @Mock JwtUtil jwtUtil;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.repo.iemr.DiagnosticResultRepo diagnosticResultRepo;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.service.TBStopVisitService tbStopVisitService;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.service.CampConfigService campConfigService;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.repo.identity.BeneficiaryRepo beneficiaryRepo;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.integration.provider.DiagnosticProviderFactory diagnosticProviderFactory;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.repo.iemr.TBSuspectedRepo tbSuspectedRepo;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.service.DiagnosticDocumentService diagnosticDocumentService;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.repo.iemr.DiagnosticDocumentRepo diagnosticDocumentRepo;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.config.DiagnosticPollSettings diagnosticPollSettings;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.repo.iemr.EmployeeMasterRepo employeeMasterRepo;
    @InjectMocks DiagnosticOrderServiceImpl service;

    private DiagnosticOrder order(String status) {
        DiagnosticOrder o = new DiagnosticOrder();
        o.setBeneficiaryId(55L);
        o.setOrderType("XRAY_CHEST");
        o.setStatus(status);
        o.setOrderEvent("ORDER");
        return o;
    }

    private void stubOrder(String status) {
        when(jwtUtil.extractUsername(any())).thenReturn("nurse1");
        when(diagnosticOrderRepo.findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(eq(55L), anyString()))
                .thenReturn(Optional.of(order(status)));
        when(diagnosticOrderRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(diagnosticOrderRepo.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(diagnosticOrderRepo.saveWithVanSerialNo(any())).thenAnswer(i -> i.getArgument(0));
        when(retestRequestService.markSubmitted(anyLong(), anyString(), anyString(), anyLong())).thenReturn(List.of(9L));
    }

    @Test
    void closingWithoutAResultLeavesTheRetestPending() throws Exception {
        stubOrder("PENDING");
        ManualDiagnosticResultRequestDto r = new ManualDiagnosticResultRequestDto();
        r.setBeneficiaryId(55L);
        r.setOrderType("XRAY_CHEST");
        r.setReasonToCloseXray("Patient refused");

        assertNotNull(service.submitManualResult(r, "jwt"));
        verify(retestRequestService, never()).markSubmitted(anyLong(), anyString(), anyString(), anyLong());
    }

    @Test
    void submittingAResultStillResolvesTheRetest() throws Exception {
        stubOrder("PENDING");
        ManualDiagnosticResultRequestDto r = new ManualDiagnosticResultRequestDto();
        r.setBeneficiaryId(55L);
        r.setOrderType("XRAY_CHEST");
        r.setResultSummary("NORMAL");

        assertNotNull(service.submitManualResult(r, "jwt"));
        verify(retestRequestService).markSubmitted(55L, "XRAY_CHEST", "nurse1", 0L);
    }

    @Test
    void retestsAreMarkedOnlyUpToTheKeyReadBeforeTheSave() throws Exception {
        stubOrder("PENDING");
        when(retestRequestService.latestRequestKey()).thenReturn(41L);
        ManualDiagnosticResultRequestDto r = new ManualDiagnosticResultRequestDto();
        r.setBeneficiaryId(55L);
        r.setOrderType("XRAY_CHEST");
        r.setResultSummary("NORMAL");

        service.submitManualResult(r, "jwt");
        org.mockito.InOrder inOrder = inOrder(retestRequestService, diagnosticOrderRepo);
        inOrder.verify(retestRequestService).latestRequestKey();
        inOrder.verify(diagnosticOrderRepo).save(any());
        inOrder.verify(retestRequestService).markSubmitted(55L, "XRAY_CHEST", "nurse1", 41L);
    }

    @Test
    void failedRetestMarkingFailsTheCallAndTheSameResultAgainFinishesIt() throws Exception {
        stubOrder("PENDING");
        when(retestRequestService.markSubmitted(anyLong(), anyString(), anyString(), anyLong()))
                .thenThrow(new RuntimeException("deadlock"));
        ManualDiagnosticResultRequestDto r = new ManualDiagnosticResultRequestDto();
        r.setBeneficiaryId(55L);
        r.setOrderType("XRAY_CHEST");
        r.setResultSummary("NORMAL");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> service.submitManualResult(r, "jwt"));
        assertTrue(e.getMessage().contains("result was saved"));

        // Retry: the order is COMPLETED now, with that manual result saved a moment ago.
        DiagnosticOrder completed = order("COMPLETED");
        completed.setExternalOrderId("ext-1");
        completed.setManuallyEnteredBy("nurse1");
        when(diagnosticOrderRepo.findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(eq(55L), anyString()))
                .thenReturn(Optional.of(completed));
        when(diagnosticResultRepo.findByExternalOrderIdAndResultTypeAndDeletedFalse("ext-1", "XRAY_CHEST"))
                .thenReturn(Optional.of(result("NORMAL", 60_000)));
        reset(retestRequestService);
        when(retestRequestService.markSubmitted(anyLong(), anyString(), anyString(), anyLong())).thenReturn(List.of(9L));
        clearInvocations(diagnosticOrderRepo);

        assertNotNull(service.submitManualResult(r, "jwt"));
        verify(diagnosticOrderRepo, never()).save(any());
        verify(retestRequestService).markSubmitted(eq(55L), eq("XRAY_CHEST"), eq("nurse1"), anyLong());
    }

    @Test
    void aDifferentOrOldResultForACompletedOrderIsStillRejected() {
        stubOrder("COMPLETED");
        DiagnosticOrder completed = order("COMPLETED");
        completed.setExternalOrderId("ext-1");
        completed.setManuallyEnteredBy("nurse1");
        when(diagnosticOrderRepo.findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(eq(55L), anyString()))
                .thenReturn(Optional.of(completed));
        ManualDiagnosticResultRequestDto r = new ManualDiagnosticResultRequestDto();
        r.setBeneficiaryId(55L);
        r.setOrderType("XRAY_CHEST");
        r.setResultSummary("TB Presumptive");

        when(diagnosticResultRepo.findByExternalOrderIdAndResultTypeAndDeletedFalse("ext-1", "XRAY_CHEST"))
                .thenReturn(Optional.of(result("NORMAL", 60_000)));
        assertThrows(IllegalStateException.class, () -> service.submitManualResult(r, "jwt"));

        r.setResultSummary("NORMAL");
        when(diagnosticResultRepo.findByExternalOrderIdAndResultTypeAndDeletedFalse("ext-1", "XRAY_CHEST"))
                .thenReturn(Optional.of(result("NORMAL", 2 * 3600_000L)));
        assertThrows(IllegalStateException.class, () -> service.submitManualResult(r, "jwt"));
        verify(retestRequestService, never()).markSubmitted(anyLong(), anyString(), anyString(), anyLong());
    }

    @Test
    void olderOrderDoesNotOverwriteTbSuspectedOnceANewerOrderHasAResult() throws Exception {
        DiagnosticOrder older = order("COMPLETED");
        older.setId(10L);
        when(diagnosticOrderRepo.hasNewerOrderWithResult(55L, "XRAY_CHEST", 10L)).thenReturn(true);
        java.lang.reflect.Method m = DiagnosticOrderServiceImpl.class.getDeclaredMethod("recordTbSuspectedResult",
                DiagnosticOrder.class, com.iemr.flw.domain.iemr.DiagnosticResult.class, String.class, boolean.class);
        m.setAccessible(true);
        m.invoke(service, older, result("NORMAL", 0), null, false);
        verify(tbSuspectedRepo, never()).save(any());

        when(diagnosticOrderRepo.hasNewerOrderWithResult(55L, "XRAY_CHEST", 10L)).thenReturn(false);
        m.invoke(service, older, result("NORMAL", 0), null, false);
        verify(tbSuspectedRepo).save(any());
    }

    @Test
    void automaticMtbFollowUpReusesACompletedOrderButAUserPushDoesNot() throws Exception {
        DiagnosticOrder completedMtb = order("COMPLETED");
        completedMtb.setOrderType("MTB");
        completedMtb.setId(20L);
        completedMtb.setVisitCode(0L); // the visit the mocked visit service returns
        when(diagnosticOrderRepo.findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(55L, "MTB"))
                .thenReturn(Optional.of(completedMtb));
        when(diagnosticOrderRepo.saveWithVanSerialNo(any())).thenAnswer(i -> i.getArgument(0));
        when(beneficiaryRepo.getRegIDFromBenId(55L)).thenReturn(5500L);
        com.iemr.flw.dto.DiagnosticOrderRequestDto req = new com.iemr.flw.dto.DiagnosticOrderRequestDto();
        req.setBeneficiaryId(55L);
        req.setOrderType("MTB");
        req.setPatient(new com.iemr.flw.dto.DiagnosticOrderRequestDto.PatientDto());
        java.lang.reflect.Method m = DiagnosticOrderServiceImpl.class.getDeclaredMethod("createAndPushOrderLocked",
                com.iemr.flw.dto.DiagnosticOrderRequestDto.class, String.class, boolean.class);
        m.setAccessible(true);

        assertSame(completedMtb, m.invoke(service, req, "SYSTEM", true));
        verify(diagnosticOrderRepo, never()).saveWithVanSerialNo(any());

        assertNotSame(completedMtb, m.invoke(service, req, "nurse1", false));
        verify(diagnosticOrderRepo).saveWithVanSerialNo(any());
    }

    private static com.iemr.flw.domain.iemr.DiagnosticResult result(String summary, long ageMs) {
        com.iemr.flw.domain.iemr.DiagnosticResult row = new com.iemr.flw.domain.iemr.DiagnosticResult();
        row.setResultSummary(summary);
        row.setResultType("XRAY_CHEST");
        row.setLastModDate(new java.sql.Timestamp(System.currentTimeMillis() - ageMs));
        return row;
    }

    @Test
    void bothResultAndCloseReasonIsStillRejected() {
        ManualDiagnosticResultRequestDto r = new ManualDiagnosticResultRequestDto();
        r.setBeneficiaryId(55L);
        r.setOrderType("XRAY_CHEST");
        r.setResultSummary("NORMAL");
        r.setReasonToCloseXray("Patient refused");
        assertThrows(IllegalArgumentException.class, () -> service.submitManualResult(r, "jwt"));
        verify(retestRequestService, never()).markSubmitted(anyLong(), anyString(), anyString(), anyLong());
    }
}
