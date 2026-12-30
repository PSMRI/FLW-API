package com.iemr.flw.service.impl;

import com.iemr.flw.domain.iemr.DiagnosticOrder;
import com.iemr.flw.domain.iemr.DiagnosticResult;
import com.iemr.flw.domain.iemr.TBSuspected;
import com.iemr.flw.integration.provider.DiagnosticPollResult;
import com.iemr.flw.integration.provider.DiagnosticProvider;
import com.iemr.flw.integration.provider.DiagnosticProviderFactory;
import com.iemr.flw.integration.provider.TrueNatResultRules;
import com.iemr.flw.masterEnum.DiagnosticOrderStatus;
import com.iemr.flw.repo.iemr.DiagnosticOrderRepo;
import com.iemr.flw.repo.iemr.DiagnosticResultRepo;
import com.iemr.flw.repo.iemr.TBSuspectedRepo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.BeanUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The document back-fill must not lose an MDR RIF result that was entered by hand. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DiagnosticOrderServiceImplTest {

    private static final Long ORDER_ID = 9L;
    private static final String EXTERNAL_ID = "ext-1";

    @Mock private DiagnosticOrderRepo diagnosticOrderRepo;
    @Mock private DiagnosticResultRepo diagnosticResultRepo;
    @Mock private TBSuspectedRepo tbSuspectedRepo;
    @Mock private DiagnosticProviderFactory providerFactory;
    @Mock private DiagnosticProvider provider;
    @InjectMocks private DiagnosticOrderServiceImpl service;

    // tb_diagnostic_result rows of the order by result_type. Reads and saves copy, like separate transactions.
    private final Map<String, DiagnosticResult> rows = new HashMap<>();
    private final TBSuspected referral = new TBSuspected();

    @BeforeEach
    void setUp() {
        when(tbSuspectedRepo.findFirstByBenIdOrderByCreatedDateDesc(any())).thenReturn(referral);
        when(providerFactory.getProvider(any())).thenReturn(provider);
        when(diagnosticResultRepo.findByExternalOrderIdAndResultTypeAndDeletedFalse(any(), any()))
                .thenAnswer(i -> Optional.ofNullable(rows.get(i.<String>getArgument(1))).map(this::copy));
        when(diagnosticResultRepo.findByExternalOrderIdAndResultType(any(), any()))
                .thenAnswer(i -> Optional.ofNullable(rows.get(i.<String>getArgument(1))).map(this::copy));
        when(diagnosticResultRepo.saveWithVanSerialNo(any())).thenAnswer(i -> {
            DiagnosticResult row = i.getArgument(0);
            rows.put(row.getResultType(), copy(row));
            return copy(row);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "IN_PROGRESS", "FAILED"})
    void legacyRifOrderKeepsManualResultWhenVendorHasNone(String vendorStatus) throws Exception {
        DiagnosticOrder order = completedOrder("MDR_RIF");
        store("MDR_RIF", "Non DR TB");
        vendorReplies(null, null, null, vendorStatus);

        service.fetchMissingDocuments(order);

        assertRow("MDR_RIF", "COMPLETED", "Non DR TB");
        assertEquals("COMPLETED", order.getStatus());
        // Nothing new: not rewritten, so it isn't uploaded again every hour.
        verify(diagnosticResultRepo, never()).saveWithVanSerialNo(any());
        verify(diagnosticOrderRepo, never()).save(any());
    }

    @Test
    void legacyRifOrderTakesVendorResultWhenItArrives() throws Exception {
        DiagnosticOrder order = completedOrder("MDR_RIF");
        store("MDR_RIF", "Non DR TB");
        vendorReplies("DR TB", "COMPLETED", "DR TB", "COMPLETED");

        service.fetchMissingDocuments(order);

        assertRow("MDR_RIF", "COMPLETED", "DR TB");
        assertTrue(rows.get("MDR_RIF").getDrugResistancePresence());
        assertEquals("DR TB", referral.getMdrRifResult());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "IN_PROGRESS", "FAILED"})
    void mtbOrderKeepsManualRifWhenVendorHasNone(String vendorStatus) throws Exception {
        DiagnosticOrder order = completedOrder("MTB");
        store("MTB", "TB Positive");
        store("MDR_RIF", "Non DR TB");
        vendorReplies("TB Positive", "COMPLETED", null, vendorStatus);

        service.fetchMissingDocuments(order);

        assertRow("MTB", "COMPLETED", "TB Positive");
        assertRow("MDR_RIF", "COMPLETED", "Non DR TB");
        assertEquals("COMPLETED", order.getStatus());
    }

    @Test
    void mtbOrderTakesVendorRifResultWhenItArrives() throws Exception {
        DiagnosticOrder order = completedOrder("MTB");
        store("MTB", "TB Positive");
        store("MDR_RIF", "Non DR TB");
        vendorReplies("TB Positive", "COMPLETED", "DR TB", "COMPLETED");

        service.fetchMissingDocuments(order);

        assertRow("MDR_RIF", "COMPLETED", "DR TB");
        assertEquals("DR TB", referral.getMdrRifResult());
    }

    @Test
    void mtbCorrectionWithFailedVendorRifKeepsOrderCompleted() throws Exception {
        DiagnosticOrder order = completedOrder("MTB");
        store("MTB", "TB Negative");
        store("MDR_RIF", "Non DR TB");
        vendorReplies("TB Positive", "COMPLETED", null, "FAILED");

        service.fetchMissingDocuments(order);

        assertRow("MTB", "COMPLETED", "TB Positive");
        assertRow("MDR_RIF", "COMPLETED", "Non DR TB");
        assertEquals("COMPLETED", order.getStatus());
    }

    @Test
    void storedInvalidRifDoesNotCloseTheOrderWhenAnotherValueChanges() throws Exception {
        DiagnosticOrder order = completedOrder("MTB");
        store("MTB", "TB Positive");
        rows.get("MTB").setTbPresence(null); // older rows have none; the vendor sends one
        store("MDR_RIF", "Invalid/Error");
        vendorReplies("TB Positive", "COMPLETED", null, "PENDING");

        service.fetchMissingDocuments(order);

        assertEquals("COMPLETED", order.getStatus());
        assertRow("MDR_RIF", "COMPLETED", "Invalid/Error");
        assertTrue(rows.get("MTB").getTbPresence());
    }

    @Test
    void failedVendorRifWithoutStoredRifStillFailsTheOrder() throws Exception {
        DiagnosticOrder order = completedOrder("MTB");
        store("MTB", "TB Positive");
        vendorReplies("TB Positive", "COMPLETED", null, "FAILED");

        service.fetchMissingDocuments(order);

        // FAILED lets the RIF result be entered by hand.
        assertEquals("FAILED", order.getStatus());
    }

    @Test
    void mtbOrderWithoutStoredRifStillRecordsWaitingVendorRif() throws Exception {
        DiagnosticOrder order = completedOrder("MTB");
        store("MTB", "TB Positive");
        vendorReplies("TB Positive", "COMPLETED", null, "PENDING");

        service.fetchMissingDocuments(order);

        assertEquals("PENDING", rows.get("MDR_RIF").getProviderStatus());
        assertNull(rows.get("MDR_RIF").getResultSummary());
    }

    private DiagnosticOrder completedOrder(String orderType) {
        DiagnosticOrder order = new DiagnosticOrder();
        order.setId(ORDER_ID);
        order.setBeneficiaryId(5L);
        order.setOrderType(orderType);
        order.setStatus("COMPLETED");
        order.setExternalOrderId(EXTERNAL_ID);
        order.setProviderOrderId("vendor-1");
        order.setManuallyEnteredBy("nurse");
        order.setDeleted(false);
        when(diagnosticOrderRepo.findById(ORDER_ID)).thenReturn(Optional.of(order));
        return order;
    }

    private void store(String resultType, String summary) {
        DiagnosticResult row = new DiagnosticResult();
        row.setId((long) rows.size() + 1);
        row.setExternalOrderId(EXTERNAL_ID);
        row.setResultType(resultType);
        row.setProviderStatus("COMPLETED");
        row.setResultSummary(summary);
        row.setTbPresence(TrueNatResultRules.classifyTbPresence("MTB", summary));
        row.setDeleted(false);
        rows.put(resultType, row);
    }

    private void vendorReplies(String summary, String status, String rifSummary, String rifStatus) throws Exception {
        DiagnosticPollResult reply = new DiagnosticPollResult(DiagnosticOrderStatus.fromString(rifStatus), "vendor-1",
                summary, null, null, null, TrueNatResultRules.classifyTbPresence("MTB", summary), null,
                TrueNatResultRules.classifyDrugResistance(rifSummary), rifSummary, rifStatus);
        reply.setMainStatus(status);
        when(provider.pollResult(any(), anyBoolean())).thenReturn(reply);
    }

    private void assertRow(String resultType, String status, String summary) {
        assertEquals(status, rows.get(resultType).getProviderStatus());
        assertEquals(summary, rows.get(resultType).getResultSummary());
    }

    private DiagnosticResult copy(DiagnosticResult row) {
        DiagnosticResult copy = new DiagnosticResult();
        BeanUtils.copyProperties(row, copy);
        return copy;
    }
}
