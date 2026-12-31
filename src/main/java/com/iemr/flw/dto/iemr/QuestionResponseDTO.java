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

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Outbound representation of a single question's stored answer.
 * For MCQ/CHECKBOX_MULTI/DROPDOWN_MULTI questions, multiple QuestionResponseDTO entries share the same questionId.
 *
 * @author Piramal Swasthya
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QuestionResponseDTO {
    private String syncedBy;
    private java.sql.Timestamp syncedDate;


    private Long questionResponseId;
    private Long questionId;
    private String questionUuid;
    /** Populated for RADIO, DROPDOWN, MCQ, CHECKBOX, CHECKBOX_MULTI, and DROPDOWN_MULTI answers. */
    private Long optionId;
    /** optionValue of the selected option; null when optionId is null. */
    private String optionValue;
    /** Stable across form versions; null when optionId is null. */
    private String optionUuid;
    /** Populated for TEXT, DATE, AUTO_FILL, NUMBER_PICKER answers. */
    private String answerText;
}
