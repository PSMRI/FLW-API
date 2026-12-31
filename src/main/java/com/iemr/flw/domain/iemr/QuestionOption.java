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
package com.iemr.flw.domain.iemr;

import com.iemr.flw.masterEnum.FormType;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

/**
 * A selectable option for a RADIO, DROPDOWN, or MCQ question.
 */
@Entity
@Table(name = "t_question_option", schema = "db_iemr")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class QuestionOption {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "optionId")
    private Long optionId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "questionId", nullable = false)
    @ToString.Exclude
    private SectionQuestion sectionQuestion;

    @Column(name = "optionLabel", nullable = false, length = 255)
    private String optionLabel;

    @Column(name = "optionLabel_hindi", length = 100)
    private String optionLabelHindi;

    @Column(name = "optionValue", nullable = false, length = 100)
    private String optionValue;

    /** Stable across every version of a form (formType + optionValue), unlike optionId — see {@link #buildOptionUuid}. */
    @Column(name = "optionUuid", length = 255)
    private String optionUuid;

    @Column(name = "optionValue_hindi", length = 100)
    private String optionValueHindi;

    @Column(name = "displayOrder", nullable = false)
    private Integer displayOrder;

    /** Soft-delete flag: false means removed from its question. Never hard-deleted — historical
     *  QuestionResponse rows reference optionId as a plain Long outside JPA's cascade graph. */
    @Column(name = "isActive", nullable = false)
    private Boolean isActive = true;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @Column(name = "updated_by", length = 100)
    private String updatedBy;

    @OneToMany(mappedBy = "questionOption", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @ToString.Exclude
    private List<OptionCondition> conditions = new ArrayList<>();

    @Column(name = "vanID")
    private Integer vanID;

    @Column(name = "parkingPlaceID")
    private Integer parkingPlaceID;

    @Column(name = "processed")
    private String processed = "N";

    @Column(name = "vanSerialNo")
    private Long vanSerialNo;

    @org.hibernate.annotations.CreationTimestamp
    @Column(name = "SyncedDate")
    private Timestamp syncedDate;

    @Column(name = "Syncedby", length = 50)
    private String syncedBy;

    @Column(name = "SyncFailureReason")
    private String syncFailureReason;

    /** e.g. (OCCUPATION_CONTACT_TRACING, "Yes") → "OCCUPATION_CONTACT_TRACING_YES". */
    public static String buildOptionUuid(FormType formType, String optionValue) {
        String normalized = optionValue.toUpperCase()
                .replaceAll("[^A-Z0-9]+", "_")
                .replaceAll("^_+|_+$", "");
        return formType.name() + "_" + normalized;
    }
}
