package com.iemr.flw.service.impl;

import com.iemr.flw.domain.iemr.BenVisitDetail;
import com.iemr.flw.domain.iemr.StopTBGeneralExamination;
import com.iemr.flw.repo.identity.BeneficiaryRepo;
import com.iemr.flw.repo.iemr.BenAnthropometryRepo;
import com.iemr.flw.repo.iemr.BenPhysicalVitalRepo;
import com.iemr.flw.repo.iemr.PhyGeneralExaminationRepo;
import com.iemr.flw.repo.iemr.StopTBGeneralExaminationRepo;
import com.iemr.flw.service.CampConfigService;
import com.iemr.flw.service.TBStopVisitService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** SpO2 and Haemoglobin on the nurse General Examination (AMM-2802). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StopTBServiceImplTest {

    private static final Long BEN_REG_ID = 101L;
    private static final Long VISIT_CODE = 5001L;

    @Mock private CampConfigService campConfigService;
    @Mock private TBStopVisitService tbStopVisitService;
    @Mock private BeneficiaryRepo beneficiaryRepo;
    @Mock private StopTBGeneralExaminationRepo generalExaminationRepo;
    @Mock private BenAnthropometryRepo benAnthropometryRepo;
    @Mock private BenPhysicalVitalRepo benPhysicalVitalRepo;
    @Mock private PhyGeneralExaminationRepo phyGeneralExaminationRepo;

    @InjectMocks private StopTBServiceImpl service;

    @BeforeEach
    void setUp() {
        BenVisitDetail visit = new BenVisitDetail();
        visit.setVisitCode(VISIT_CODE);
        when(tbStopVisitService.getOrCreateVisitForToday(any(), any(), any(), any(), any())).thenReturn(visit);
    }

    private static Map<String, Object> payload() {
        Map<String, Object> data = new HashMap<>();
        data.put("beneficiaryRegID", BEN_REG_ID);
        data.put("createdBy", "nurse");
        return data;
    }

    private StopTBGeneralExamination saveAndCapture(Map<String, Object> data) throws Exception {
        service.saveGeneralExamination(List.of(data));
        ArgumentCaptor<StopTBGeneralExamination> captor = ArgumentCaptor.forClass(StopTBGeneralExamination.class);
        verify(generalExaminationRepo).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void savesBothValues() throws Exception {
        Map<String, Object> data = payload();
        data.put("spo2", 93);
        data.put("haemoglobin", 9.5);
        data.put("referralToHWCNeeded", false);

        StopTBGeneralExamination exam = saveAndCapture(data);

        assertEquals(93, exam.getSpo2());
        assertEquals(9.5, exam.getHaemoglobin());
        // The app decides the referral; low values here must not change what it sent.
        assertEquals(false, exam.getReferralToHWCNeeded());
    }

    @Test
    void savesWhenOnlyOneValueIsSent() throws Exception {
        Map<String, Object> data = payload();
        data.put("haemoglobin", 12); // a whole number arrives as an Integer

        StopTBGeneralExamination exam = saveAndCapture(data);

        assertNull(exam.getSpo2());
        assertEquals(12.0, exam.getHaemoglobin());
    }

    @Test
    void savesWhenAnOlderAppSendsNeitherField() throws Exception {
        Map<String, Object> data = payload();
        data.put("pulseRate", 72);

        StopTBGeneralExamination exam = saveAndCapture(data);

        assertEquals(72, exam.getPulseRate());
        assertNull(exam.getSpo2());
        assertNull(exam.getHaemoglobin());
    }

    @Test
    void savesWhenBothValuesAreNull() throws Exception {
        Map<String, Object> data = payload();
        data.put("spo2", null);
        data.put("haemoglobin", null);

        StopTBGeneralExamination exam = saveAndCapture(data);

        assertNull(exam.getSpo2());
        assertNull(exam.getHaemoglobin());
    }

    @Test
    void sameDayEditUpdatesTheExistingExamination() throws Exception {
        StopTBGeneralExamination existing = new StopTBGeneralExamination();
        existing.setId(7L);
        existing.setSpo2(93);
        when(generalExaminationRepo.findByBeneficiaryRegIDAndVisitCode(BEN_REG_ID, VISIT_CODE)).thenReturn(existing);
        Map<String, Object> data = payload();
        data.put("spo2", 97);

        StopTBGeneralExamination exam = saveAndCapture(data);

        assertEquals(7L, exam.getId());
        assertEquals(97, exam.getSpo2());
    }

    @Test
    @SuppressWarnings("unchecked")
    void getAllReturnsBothValuesAndNullForOldRecords() throws Exception {
        StopTBGeneralExamination recorded = new StopTBGeneralExamination();
        recorded.setSpo2(93);
        recorded.setHaemoglobin(9.5);
        when(generalExaminationRepo.findAllByProviderServiceMapID(1))
                .thenReturn(List.of(recorded, new StopTBGeneralExamination()));

        Map<String, Object> response = service.getAllGeneralExaminations(1, null);

        List<Map<String, Object>> items = response.values().stream()
                .filter(List.class::isInstance).map(v -> (List<Map<String, Object>>) v).findFirst().orElseThrow();
        assertEquals(93, items.get(0).get("spo2"));
        assertEquals(9.5, items.get(0).get("haemoglobin"));
        assertTrue(items.get(1).containsKey("spo2") && items.get(1).containsKey("haemoglobin"));
        assertNull(items.get(1).get("spo2"));
        assertNull(items.get(1).get("haemoglobin"));
    }
}
