/*
 * AMRIT – Accessible Medical Records via Integrated Technologies
 * Integrated EHR (Electronic Health Records) Solution
 *
 * Copyright (C) "Piramal Swasthya Management and Research Institute"
 *
 * This file is part of AMRIT.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see https://www.gnu.org/licenses/.
 */
package com.iemr.flw.service.impl;

import com.iemr.flw.domain.iemr.FormResponse;
import com.iemr.flw.domain.iemr.FormSection;
import com.iemr.flw.domain.iemr.FormVersion;
import com.iemr.flw.domain.iemr.QuestionOption;
import com.iemr.flw.domain.iemr.QuestionResponse;
import com.iemr.flw.domain.iemr.SectionQuestion;
import com.iemr.flw.domain.iemr.SectionResponse;
import com.iemr.flw.dto.iemr.FormResponseDTO;
import com.iemr.flw.dto.iemr.FormResponseRequest;
import com.iemr.flw.dto.iemr.QuestionAnswerRequest;
import com.iemr.flw.dto.iemr.QuestionResponseDTO;
import com.iemr.flw.dto.iemr.SectionAnswerRequest;
import com.iemr.flw.dto.iemr.SectionResponseDTO;
import com.iemr.flw.repo.iemr.FormResponseRepo;
import com.iemr.flw.repo.iemr.FormSectionRepo;
import com.iemr.flw.repo.iemr.FormVersionRepo;
import com.iemr.flw.repo.iemr.QuestionOptionRepo;
import com.iemr.flw.repo.iemr.QuestionResponseRepo;
import com.iemr.flw.repo.iemr.SectionQuestionRepo;
import com.iemr.flw.repo.iemr.SectionResponseRepo;
import com.iemr.flw.masterEnum.FormResponseStatus;
import com.iemr.flw.masterEnum.QuestionType;
import com.iemr.flw.masterEnum.SectionPhase;
import com.iemr.flw.service.CampConfigService;
import com.iemr.flw.service.impl.ResponseDefinitionResolver.VersionDefinition;
import com.iemr.flw.utils.JwtUtil;
import com.iemr.flw.utils.exception.IEMRException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Saves a single dynamic form response in its own REQUIRES_NEW transaction.
 * Used by submitBulk so that each item in the batch is independently committed or rolled back —
 * a failed item does not affect sibling items in the same bulk request.
 *
 * @author Piramal Swasthya
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class FormResponseItemSaver {

    private static final String SECTION_STATUS_DONE = "DONE";
    private static final String SECTION_STATUS_REFUSED = "REFUSED";

    private final FormResponseRepo formResponseRepo;
    private final SectionResponseRepo sectionResponseRepo;
    private final QuestionResponseRepo questionResponseRepo;
    private final FormVersionRepo formVersionRepo;
    private final FormSectionRepo formSectionRepo;
    private final SectionQuestionRepo sectionQuestionRepo;
    private final QuestionOptionRepo questionOptionRepo;
    private final JwtUtil jwtUtil;
    private final CampConfigService campConfigService;
    private final ConsentRefusalEvaluator consentRefusalEvaluator;
    private final ConditionalAnswerPruner conditionalAnswerPruner;
    private final ResponseDefinitionResolver definitionResolver;

    /**
     * Saves one form response in its own independent REQUIRES_NEW transaction.
     * Order: validate → delete old → save new. If save fails the transaction rolls back,
     * restoring the deleted rows automatically.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public FormResponseDTO saveForBulk(FormResponseRequest req, String jwtToken) throws IEMRException {
        String actor = jwtUtil.extractUserId(jwtToken).toString();
        Integer vanID = campConfigService.getVanID();
        Integer parkingPlaceID = campConfigService.getParkingPlaceID();
        FormVersion version = resolveLatestVersion(req.getFormUuid());
        Timestamp now = new Timestamp(System.currentTimeMillis());

        // Step 1: Validate all section + question UUIDs BEFORE any writes or deletes
        validateRequest(req, version);

        String responseStatus = consentRefusalEvaluator.isConsentRefused(req)
                ? FormResponseStatus.REFUSED.name()
                : FormResponseStatus.SUBMITTED.name();

        // Step 2: Check for an existing response for this beneficiary+form
        List<FormResponse> existing = formResponseRepo.findByBeneficiaryIdAndFormUuidAndVersionNumber(
                req.getBeneficiaryId(), req.getFormUuid(), version.getVersionNumber());

        FormResponse formResponse;
        if (!existing.isEmpty()) {
            formResponse = existing.get(0);
            Long responseId = formResponse.getResponseId();

            // Step 3: Update FormResponse header
            formResponse.setStatus(responseStatus);
            formResponse.setSubmittedAt(now);
            formResponse.setUpdatedBy(actor);
            formResponse.setLastFollowUpAt(now);
            formResponse = formResponseRepo.save(formResponse);
            log.info("saveForBulk: overwriting responseId={} for beneficiaryId={}",
                    formResponse.getResponseId(), req.getBeneficiaryId());
        } else {
            formResponse = createFormResponse(req, version, now, actor, vanID, parkingPlaceID, responseStatus);
        }

        // Step 5: Insert fresh sections and answers
        return processSections(formResponse, req, version, actor, vanID, parkingPlaceID);
    }

    /** Pre-flight: validates every sectionUuid and questionUuid in the request exist in the form. */
    private void validateRequest(FormResponseRequest req, FormVersion version) {
        List<FormSection> allSections =
                formSectionRepo.findByFormVersion_VersionIdOrderByDisplayOrderAsc(version.getVersionId());
        Map<String, FormSection> sectionByUuid = allSections.stream()
                .collect(Collectors.toMap(FormSection::getSectionUuid, Function.identity()));

        Set<Long> sectionIds = allSections.stream()
                .map(FormSection::getSectionId)
                .collect(Collectors.toSet());
        List<SectionQuestion> allQuestions =
                sectionQuestionRepo.findBySectionIdsOrderByDisplayOrderAsc(sectionIds);
        Map<Long, Set<String>> questionUuidsBySectionId = allQuestions.stream()
                .collect(Collectors.groupingBy(
                        q -> q.getFormSection().getSectionId(),
                        Collectors.mapping(SectionQuestion::getQuestionUuid, Collectors.toSet())));

        for (SectionAnswerRequest sectionReq : req.getSections()) {
            FormSection section = sectionByUuid.get(sectionReq.getSectionUuid());
            if (section == null) {
                throw new NoSuchElementException(
                        "Section '" + sectionReq.getSectionUuid() +
                        "' not found in form '" + req.getFormUuid() + "'");
            }
            Set<String> validQuestions =
                    questionUuidsBySectionId.getOrDefault(section.getSectionId(), Set.of());
            for (QuestionAnswerRequest answer : sectionReq.getAnswers()) {
                if (answer.getQuestionUuid() != null
                        && !validQuestions.contains(answer.getQuestionUuid())) {
                    throw new NoSuchElementException(
                            "Question '" + answer.getQuestionUuid() +
                            "' not found in section '" + sectionReq.getSectionUuid() + "'");
                }
            }
        }
    }

    // ---- private helpers ----

    private FormVersion resolveLatestVersion(String formUuid) {
        return formVersionRepo.findByDynamicForm_FormUuidAndIsLatest(formUuid, true)
                .orElseThrow(() -> new NoSuchElementException(
                        "No active FormVersion found for form: " + formUuid));
    }

    private FormResponse createFormResponse(FormResponseRequest req, FormVersion version, Timestamp now, String actor,
            Integer vanID, Integer parkingPlaceID, String status) {
        FormResponse formResponse = FormResponse.builder()
                .beneficiaryId(req.getBeneficiaryId())
                .formUuid(version.getDynamicForm().getFormUuid())
                .versionNumber(version.getVersionNumber())
                .officerId(req.getOfficerId())
                .status(status)
                .createdBy(actor)
                .updatedBy(actor)
                .submittedAt(now)
                .lastFollowUpAt(now)
                .vanID(vanID)
                .parkingPlaceID(parkingPlaceID)
                .build();
        formResponse = formResponseRepo.save(formResponse);
        formResponseRepo.updateVanSerialNo(formResponse.getResponseId(), formResponse.getResponseId());
        // Keep the managed entity in step: a later save/flush of it would otherwise write
        // vanSerialNo back to NULL.
        formResponse.setVanSerialNo(formResponse.getResponseId());
        return formResponse;
    }

    private FormResponseDTO processSections(FormResponse formResponse, FormResponseRequest req, FormVersion version, String actor,
            Integer vanID, Integer parkingPlaceID) {
        List<FormSection> allSections =
                formSectionRepo.findByFormVersion_VersionIdOrderByDisplayOrderAsc(version.getVersionId());
        Map<String, FormSection> sectionByUuid = allSections.stream()
                .collect(Collectors.toMap(FormSection::getSectionUuid, Function.identity()));

        Set<Long> sectionIds = allSections.stream()
                .map(FormSection::getSectionId)
                .collect(Collectors.toSet());

        List<SectionQuestion> allQuestions =
                sectionQuestionRepo.findBySectionIdsOrderByDisplayOrderAsc(sectionIds);
        Map<Long, Map<String, SectionQuestion>> questionsBySection = allQuestions.stream()
                .collect(Collectors.groupingBy(
                        q -> q.getFormSection().getSectionId(),
                        Collectors.toMap(SectionQuestion::getQuestionUuid, Function.identity())));

        Set<Long> questionIds = allQuestions.stream()
                .map(SectionQuestion::getQuestionId)
                .collect(Collectors.toSet());
        Map<Long, String> questionUuidById = sectionQuestionRepo
                .findAllByVersionIdIncludingInactive(version.getVersionId()).stream()
                .collect(Collectors.toMap(SectionQuestion::getQuestionId, SectionQuestion::getQuestionUuid));
        List<QuestionOption> allOptions =
                questionOptionRepo.findByQuestionIdsOrderByDisplayOrderAsc(questionIds);
        Map<Long, Map<String, QuestionOption>> optionsByQuestion = allOptions.stream()
                .collect(Collectors.groupingBy(
                        o -> o.getSectionQuestion().getQuestionId(),
                        Collectors.toMap(QuestionOption::getOptionValue, Function.identity())));

        Map<Long, Set<Long>> childrenByParent =
                conditionalAnswerPruner.loadChildrenByParent(version.getVersionId());
        VersionDefinition responseDefinition = definitionResolver.load(
                formResponse.getFormUuid(), formResponse.getVersionNumber(), new HashMap<>());

        List<SectionResponseDTO> sectionDTOs = new ArrayList<>();
        for (SectionAnswerRequest sectionReq : req.getSections()) {
            if (sectionReq.getSectionUuid() == null) {
                throw new IllegalArgumentException(
                        "sectionUuid is null — did you send sectionCode instead?");
            }
            FormSection section = sectionByUuid.get(sectionReq.getSectionUuid());
            if (section == null) {
                throw new NoSuchElementException(
                        "Section '" + sectionReq.getSectionUuid() +
                        "' not found in form '" + req.getFormUuid() + "'");
            }

            String desiredStatus = consentRefusalEvaluator.determineSectionStatus(
                    section, sectionReq.getAnswers(), SECTION_STATUS_DONE, SECTION_STATUS_REFUSED);
            Optional<SectionResponse> sectionResponseOpt = upsertSectionResponse(
                    formResponse, section, actor, desiredStatus, vanID, parkingPlaceID);
            if (sectionResponseOpt.isEmpty()) {
                continue;
            }
            SectionResponse sectionResponse = sectionResponseOpt.get();

            if (section.getSectionPhase() == SectionPhase.POST_SUBMIT) {
                formResponse.setLastFollowUpAt(sectionResponse.getSavedAt());
                formResponseRepo.save(formResponse);
            }

            Map<String, SectionQuestion> questionMap =
                    questionsBySection.getOrDefault(section.getSectionId(), Map.of());

            List<QuestionResponse> questionResponses = processAnswers(
                    sectionResponse,
                    sectionReq.getAnswers(),
                    questionMap,
                    optionsByQuestion,
                    childrenByParent,
                    questionUuidById,
                    actor,
                    vanID,
                    parkingPlaceID);

            questionResponses = questionResponseRepo.saveAll(questionResponses);
            for (QuestionResponse qr : questionResponses) {
                questionResponseRepo.updateVanSerialNo(qr.getQuestionResponseId(), qr.getQuestionResponseId());
            }
            sectionDTOs.add(buildSectionResponseDTO(sectionResponse, questionResponses, responseDefinition));
        }

        return buildFormResponseDTO(formResponse, responseDefinition, sectionDTOs);
    }

    private Optional<SectionResponse> upsertSectionResponse(FormResponse formResponse, FormSection section, String actor,
            String status, Integer vanID, Integer parkingPlaceID) {
        Long responseId = formResponse.getResponseId();
        if (section.getSectionPhase() != SectionPhase.POST_SUBMIT) {
            Optional<SectionResponse> existing =
                    sectionResponseRepo.findByResponseUuidAndSectionUuid(formResponse.getResponseUuid(), section.getSectionUuid());
            if (existing.isPresent()) {
                if (Boolean.FALSE.equals(section.getIsEditable())) {
                    log.info("saveForBulk: section '{}' is not editable — skipping update for responseId={}",
                            section.getSectionUuid(), responseId);
                    return Optional.empty();
                }
                SectionResponse sr = existing.get();
                sr.setStatus(status);
                sr.setSavedAt(new Timestamp(System.currentTimeMillis()));
                sr.setUpdatedBy(actor);
                if (sr.getVanID() == null) { sr.setVanID(vanID); sr.setParkingPlaceID(parkingPlaceID); }
                SectionResponse updated = sectionResponseRepo.save(sr);
                sectionResponseRepo.updateVanSerialNo(updated.getSectionResponseId(), updated.getSectionResponseId());
                return Optional.of(updated);
            }
        }
        // POST_SUBMIT sections always create a new instance — this is what makes repeatable
        // follow-up visits possible; the read path already returns every row for a section.
        SectionResponse sr = SectionResponse.builder()
                .responseId(responseId)
                .responseUuid(formResponse.getResponseUuid())
                .sectionUuid(section.getSectionUuid())
                .status(status)
                .savedAt(new Timestamp(System.currentTimeMillis()))
                .createdBy(actor)
                .updatedBy(actor)
                .vanID(vanID)
                .parkingPlaceID(parkingPlaceID)
                .build();
        sr = sectionResponseRepo.save(sr);
        sectionResponseRepo.updateVanSerialNo(sr.getSectionResponseId(), sr.getSectionResponseId());
        return Optional.of(sr);
    }

    private List<QuestionResponse> processAnswers(
            SectionResponse sectionResponse,
            List<QuestionAnswerRequest> answers,
            Map<String, SectionQuestion> questionMap,
            Map<Long, Map<String, QuestionOption>> optionsByQuestion,
            Map<Long, Set<Long>> childrenByParent,
            Map<Long, String> questionUuidById,
            String actor,
            Integer vanID,
            Integer parkingPlaceID) {

        // Pass 1: clear old answers of every received question and its SHOW_QUESTION descendants,
        // so children hidden by an edited parent don't keep stale answers. Done up-front so a
        // parent listed after its child can't wipe the child's freshly inserted answer.
        Long sectionResponseId = sectionResponse.getSectionResponseId();
        conditionalAnswerPruner.deleteWithDescendants(sectionResponse.getSectionResponseUuid(),
                answeredQuestionIds(answers, questionMap), childrenByParent, questionUuidById);

        // Pass 2: insert the received answers
        List<QuestionResponse> results = new ArrayList<>();
        for (QuestionAnswerRequest answer : answers) {
            if (answer.getQuestionUuid() == null) {
                throw new IllegalArgumentException(
                        "questionUuid is null — did you send questionCode instead?");
            }
            SectionQuestion question = questionMap.get(answer.getQuestionUuid());
            if (question == null) {
                throw new NoSuchElementException(
                        "Question '" + answer.getQuestionUuid() + "' not found in section");
            }
            QuestionType type = question.getQuestionType();
            Long questionId = question.getQuestionId();

            if (type == QuestionType.DISPLAY) {
                continue;
            }

            if (type == QuestionType.RADIO || type == QuestionType.CHECKBOX || type == QuestionType.DROPDOWN) {
                if (answer.getOptionValue() != null) {
                    QuestionOption opt = resolveOption(optionsByQuestion, questionId,
                            answer.getOptionValue(), answer.getQuestionUuid());
                    results.add(QuestionResponse.builder()
                            .sectionResponseId(sectionResponseId)
                            .sectionResponseUuid(sectionResponse.getSectionResponseUuid())
                            .questionUuid(question.getQuestionUuid())
                            .optionUuid(opt != null ? opt.getOptionUuid() : null)
                            .createdBy(actor)
                            .updatedBy(actor)
                            .vanID(vanID)
                            .parkingPlaceID(parkingPlaceID)
                            .build());
                }
            } else if (type == QuestionType.MCQ || type == QuestionType.CHECKBOX_MULTI
                    || type == QuestionType.DROPDOWN_MULTI) {
                if (answer.getOptionValues() != null) {
                    for (String val : answer.getOptionValues()) {
                        QuestionOption opt = resolveOption(optionsByQuestion, questionId, val,
                                answer.getQuestionUuid());
                        results.add(QuestionResponse.builder()
                                .sectionResponseId(sectionResponseId)
                                .sectionResponseUuid(sectionResponse.getSectionResponseUuid())
                                .questionUuid(question.getQuestionUuid())
                                .optionUuid(opt != null ? opt.getOptionUuid() : null)
                                .createdBy(actor)
                                .updatedBy(actor)
                                .vanID(vanID)
                                .parkingPlaceID(parkingPlaceID)
                                .build());
                    }
                }
            } else {
                // TEXT, DATE, AUTO_FILL, NUMBER_PICKER — prefer answerText, then answerDate, then optionValue (legacy)
                String value = answer.getAnswerText() != null ? answer.getAnswerText()
                        : answer.getAnswerDate() != null ? answer.getAnswerDate()
                        : answer.getOptionValue();
                results.add(QuestionResponse.builder()
                        .sectionResponseId(sectionResponseId)
                        .sectionResponseUuid(sectionResponse.getSectionResponseUuid())
                        .questionUuid(question.getQuestionUuid())
                        .answerText(value)
                        .createdBy(actor)
                        .updatedBy(actor)
                        .vanID(vanID)
                        .parkingPlaceID(parkingPlaceID)
                        .build());
            }
        }
        return results;
    }

    /** Ids of the non-DISPLAY questions in the request; unknown/null uuids are left to processAnswers to reject. */
    private Set<Long> answeredQuestionIds(List<QuestionAnswerRequest> answers, Map<String, SectionQuestion> questionMap) {
        return answers.stream()
                .map(a -> a.getQuestionUuid() == null ? null : questionMap.get(a.getQuestionUuid()))
                .filter(q -> q != null && q.getQuestionType() != QuestionType.DISPLAY)
                .map(SectionQuestion::getQuestionId)
                .collect(Collectors.toSet());
    }

    private QuestionOption resolveOption(Map<Long, Map<String, QuestionOption>> optionsByQuestion,
            Long questionId, String optionValue, String questionUuid) {
        Map<String, QuestionOption> opts = optionsByQuestion.get(questionId);
        if (opts == null || !opts.containsKey(optionValue)) {
            log.warn("Option value '{}' not found for question '{}', storing null optionId",
                    optionValue, questionUuid);
            return null;
        }
        return opts.get(optionValue);
    }

    /** Same shape as DynamicFormResponseServiceImpl: numeric IDs are this machine's, looked up by UUID. */
    private FormResponseDTO buildFormResponseDTO(FormResponse r, VersionDefinition definition,
                                                 List<SectionResponseDTO> sections) {
        FormVersion version = definition != null ? definition.version() : null;
        return FormResponseDTO.builder()
                .responseId(r.getResponseId())
                .responseUuid(r.getResponseUuid())
                .beneficiaryId(r.getBeneficiaryId())
                .formUuid(r.getFormUuid())
                .formId(version != null ? version.getDynamicForm().getFormId() : null)
                .versionId(version != null ? version.getVersionId() : null)
                .versionNumber(r.getVersionNumber())
                .officerId(r.getOfficerId())
                .status(r.getStatus())
                .createdBy(r.getCreatedBy())
                .updatedBy(r.getUpdatedBy())
                .submittedAt(r.getSubmittedAt())
                .completedAt(r.getCompletedAt())
                .lastFollowUpAt(r.getLastFollowUpAt())
                .createdAt(r.getCreatedAt())
                .updatedAt(r.getUpdatedAt())
                .sections(sections)
                .build();
    }

    private SectionResponseDTO buildSectionResponseDTO(
            SectionResponse sr, List<QuestionResponse> answers, VersionDefinition definition) {
        List<QuestionResponseDTO> answerDTOs = answers.stream()
                .map(a -> {
                    SectionQuestion question = definition != null ? definition.question(a.getQuestionUuid()) : null;
                    QuestionOption option = definition != null
                            ? definition.option(a.getQuestionUuid(), a.getOptionUuid()) : null;
                    return QuestionResponseDTO.builder()
                            .questionResponseId(a.getQuestionResponseId())
                            .questionId(question != null ? question.getQuestionId() : null)
                            .questionUuid(a.getQuestionUuid())
                            .optionId(option != null ? option.getOptionId() : null)
                            .optionValue(option != null ? option.getOptionValue() : null)
                            .optionUuid(a.getOptionUuid())
                            .answerText(a.getAnswerText())
                            .build();
                })
                .collect(Collectors.toList());
        FormSection section = definition != null ? definition.section(sr.getSectionUuid()) : null;
        return SectionResponseDTO.builder()
                .sectionResponseId(sr.getSectionResponseId())
                .sectionId(section != null ? section.getSectionId() : null)
                .sectionUuid(sr.getSectionUuid())
                .isEditable(section != null ? section.getIsEditable() : null)
                .status(sr.getStatus())
                .savedAt(sr.getSavedAt())
                .answers(answerDTOs)
                .build();
    }
}
