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

import java.sql.Timestamp;
import java.util.List;

/**
 * Outbound representation of a saved form response including all section and question answers.
 *
 * @author Piramal Swasthya
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FormResponseDTO {
    private String syncedBy;
    private java.sql.Timestamp syncedDate;


    private Long responseId;
    /** Same on every machine, unlike responseId. */
    private String responseUuid;
    private Long beneficiaryId;
    private String formUuid;
    /** This machine's ID of the form; null when the form is not on this machine. */
    private Long formId;
    /** This machine's ID of the version the response was captured against; null when not on this machine. */
    private Long versionId;
    /** Version number of the form version this response was captured against, not necessarily the latest. */
    private Integer versionNumber;
    private Long officerId;
    private String status;
    private String createdBy;
    private String updatedBy;
    private Timestamp submittedAt;
    private Timestamp completedAt;
    private Timestamp lastFollowUpAt;
    private Timestamp createdAt;
    private Timestamp updatedAt;
    private List<SectionResponseDTO> sections;
}
