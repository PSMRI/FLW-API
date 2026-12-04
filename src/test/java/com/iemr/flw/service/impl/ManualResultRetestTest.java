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
        when(retestRequestService.markSubmitted(anyLong(), anyString(), anyString())).thenReturn(List.of(9L));
    }

    @Test
    void closingWithoutAResultLeavesTheRetestPending() throws Exception {
        stubOrder("PENDING");
        ManualDiagnosticResultRequestDto r = new ManualDiagnosticResultRequestDto();
        r.setBeneficiaryId(55L);
        r.setOrderType("XRAY_CHEST");
        r.setReasonToCloseXray("Patient refused");

        assertNotNull(service.submitManualResult(r, "jwt"));
        verify(retestRequestService, never()).markSubmitted(anyLong(), anyString(), anyString());
    }

    @Test
    void submittingAResultStillResolvesTheRetest() throws Exception {
        stubOrder("PENDING");
        ManualDiagnosticResultRequestDto r = new ManualDiagnosticResultRequestDto();
        r.setBeneficiaryId(55L);
        r.setOrderType("XRAY_CHEST");
        r.setResultSummary("NORMAL");

        assertNotNull(service.submitManualResult(r, "jwt"));
        verify(retestRequestService).markSubmitted(55L, "XRAY_CHEST", "nurse1");
    }

    @Test
    void bothResultAndCloseReasonIsStillRejected() {
        ManualDiagnosticResultRequestDto r = new ManualDiagnosticResultRequestDto();
        r.setBeneficiaryId(55L);
        r.setOrderType("XRAY_CHEST");
        r.setResultSummary("NORMAL");
        r.setReasonToCloseXray("Patient refused");
        assertThrows(IllegalArgumentException.class, () -> service.submitManualResult(r, "jwt"));
        verify(retestRequestService, never()).markSubmitted(anyLong(), anyString(), anyString());
    }
}
