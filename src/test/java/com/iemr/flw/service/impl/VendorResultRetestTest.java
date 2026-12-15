package com.iemr.flw.service.impl;

import com.iemr.flw.domain.iemr.DiagnosticOrder;
import com.iemr.flw.domain.iemr.DiagnosticResult;
import com.iemr.flw.integration.provider.DiagnosticPollResult;
import com.iemr.flw.integration.provider.DiagnosticProvider;
import com.iemr.flw.integration.provider.DiagnosticProviderFactory;
import com.iemr.flw.masterEnum.DiagnosticOrderStatus;
import com.iemr.flw.repo.iemr.DiagnosticOrderRepo;
import com.iemr.flw.repo.iemr.DiagnosticResultRepo;
import com.iemr.flw.service.RetestRequestService;
import com.iemr.flw.utils.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.InOrder;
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

/**
 * Automatic flow: a result the vendor sends (scheduled poll, /order/poll) resolves a Clinical Specialist
 * retest the same way manualResult does, so the changes feed sends the app the cxrAssessment delete.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VendorResultRetestTest {

    @Mock DiagnosticOrderRepo diagnosticOrderRepo;
    @Mock RetestRequestService retestRequestService;
    @Mock DiagnosticProviderFactory providerFactory;
    @Mock DiagnosticProvider provider;
    @Mock JwtUtil jwtUtil;
    @Mock(answer = Answers.RETURNS_MOCKS) DiagnosticResultRepo diagnosticResultRepo;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.service.TBStopVisitService tbStopVisitService;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.service.CampConfigService campConfigService;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.repo.identity.BeneficiaryRepo beneficiaryRepo;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.repo.iemr.TBSuspectedRepo tbSuspectedRepo;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.service.DiagnosticDocumentService diagnosticDocumentService;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.repo.iemr.DiagnosticDocumentRepo diagnosticDocumentRepo;
    @Mock com.iemr.flw.config.DiagnosticPollSettings diagnosticPollSettings;
    @Mock(answer = Answers.RETURNS_MOCKS) com.iemr.flw.repo.iemr.EmployeeMasterRepo employeeMasterRepo;
    @InjectMocks DiagnosticOrderServiceImpl service;

    private DiagnosticOrder order;

    @BeforeEach
    void setUp() throws Exception {
        order = new DiagnosticOrder();
        order.setId(7L);
        order.setBeneficiaryId(55L);
        order.setOrderType("XRAY_CHEST");
        order.setStatus("PENDING");
        order.setOrderEvent("ORDER");
        order.setExternalOrderId("ext-1");
        order.setProviderCode("EMRLITE");
        order.setPushResponseJson("{}");
        when(diagnosticOrderRepo.findById(7L)).thenReturn(Optional.of(order));
        when(diagnosticOrderRepo.findFirstByBeneficiaryIdAndOrderTypeAndDeletedFalseOrderByCreatedDateDesc(eq(55L), anyString()))
                .thenReturn(Optional.of(order));
        when(diagnosticOrderRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(providerFactory.getProvider(anyString())).thenReturn(provider);
        when(diagnosticPollSettings.isPollEnabled()).thenReturn(true);
        when(retestRequestService.latestRequestKey()).thenReturn(41L);
        when(retestRequestService.markSubmitted(anyLong(), anyString(), anyString(), anyLong())).thenReturn(List.of(9L));
    }

    private void vendorSends(DiagnosticOrderStatus status, String summary) throws Exception {
        when(provider.pollResult(any(), anyBoolean())).thenReturn(new DiagnosticPollResult(status, null, summary,
                null, null, null, false, null, null, null));
    }

    @Test
    void firstVendorResultMarksTheRetestBeforeTheResultIsSaved() throws Exception {
        vendorSends(DiagnosticOrderStatus.COMPLETED, "NORMAL");

        service.pollOnce(order);

        InOrder inOrder = inOrder(retestRequestService, diagnosticResultRepo);
        inOrder.verify(retestRequestService).latestRequestKey();
        inOrder.verify(retestRequestService).markSubmitted(55L, "XRAY_CHEST", "SYSTEM", 41L);
        inOrder.verify(diagnosticResultRepo).saveWithVanSerialNo(any());
    }

    @Test
    void failedMarkingSavesNoResultSoTheNextPollTriesAgain() throws Exception {
        vendorSends(DiagnosticOrderStatus.COMPLETED, "NORMAL");
        when(retestRequestService.markSubmitted(anyLong(), anyString(), anyString(), anyLong()))
                .thenThrow(new RuntimeException("deadlock"));

        assertThrows(IllegalStateException.class, () -> service.pollOnce(order));
        verify(diagnosticResultRepo, never()).saveWithVanSerialNo(any());
        assertEquals("PENDING", order.getStatus()); // still due for poll

        // Next tick: marking works, the result is saved.
        reset(retestRequestService);
        when(retestRequestService.latestRequestKey()).thenReturn(41L);
        when(retestRequestService.markSubmitted(anyLong(), anyString(), anyString(), anyLong())).thenReturn(List.of(9L));
        service.pollOnce(order);
        verify(retestRequestService).markSubmitted(55L, "XRAY_CHEST", "SYSTEM", 41L);
        verify(diagnosticResultRepo).saveWithVanSerialNo(any());
    }

    @Test
    void noResultFromTheVendorYetMarksNothing() throws Exception {
        vendorSends(DiagnosticOrderStatus.PENDING, null);

        service.pollOnce(order);

        verify(retestRequestService, never()).markSubmitted(anyLong(), anyString(), anyString(), anyLong());
    }

    @Test
    void anOrderThatAlreadyHasAResultMarksNothingAgain() throws Exception {
        DiagnosticResult stored = new DiagnosticResult();
        stored.setResultSummary("NORMAL");
        stored.setResultType("XRAY_CHEST");
        when(diagnosticResultRepo.findByExternalOrderIdAndResultTypeAndDeletedFalse("ext-1", "XRAY_CHEST"))
                .thenReturn(Optional.of(stored));
        vendorSends(DiagnosticOrderStatus.COMPLETED, "TB Presumptive");

        service.pollOnce(order);

        verify(retestRequestService, never()).markSubmitted(anyLong(), anyString(), anyString(), anyLong());
    }

    @Test
    void onDemandPollMarksTheRetestToo() throws Exception {
        vendorSends(DiagnosticOrderStatus.COMPLETED, "NORMAL");

        service.triggerManualPoll(55L, "XRAY_CHEST", null);

        verify(retestRequestService).markSubmitted(55L, "XRAY_CHEST", "SYSTEM", 41L);
    }
}
