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
package com.iemr.flw.dto.iemr;

import com.iemr.flw.masterEnum.QuestionType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * Transfer object for a question within a section.
 * visibleByDefault is computed by the service — not stored in DB.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SectionQuestionDTO {
    private String syncedBy;
    private java.sql.Timestamp syncedDate;


    private Long questionId;

    @NotBlank(message = "questionUuid is required")
    private String questionUuid;

    @NotBlank(message = "questionText is required")
    private String questionText;

    private String questionTextHindi;

    @NotNull(message = "questionType is required")
    private QuestionType questionType;

    private Boolean isMandatory = true;

    @NotNull(message = "displayOrder is required")
    private Integer displayOrder;

    private Integer maxLength;

    private String defaultValue;

    private Boolean containsPii = false;

    /** If true, the client must make sure this question has a value at least once after a new form version is sent. */
    private Boolean requiresBackFill = false;

    /** If true, the client lets the user change this question's answer after the form is submitted. */
    private Boolean editableAfterSubmit = false;

    /** Computed at read time: false if this question is a target of any OptionCondition. */
    private Boolean visibleByDefault = true;

    @Valid
    private List<QuestionOptionDTO> options = new ArrayList<>();

    @Valid
    private List<QuestionValidationDTO> validations = new ArrayList<>();
}
