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

import com.iemr.flw.masterEnum.SectionPhase;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * A section within a dynamic form version (e.g. "Section A: Disease Awareness").
 * Each section belongs to exactly one FormVersion via the version_id FK.
 */
@Entity
@Table(name = "t_form_section", schema = "db_iemr")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class FormSection {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "sectionId")
    private Long sectionId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "version_id", nullable = false)
    @ToString.Exclude
    private FormVersion formVersion;

    @Column(name = "sectionUuid", nullable = false, length = 100)
    private String sectionUuid;

    @Column(name = "sectionName", nullable = false, length = 255)
    private String sectionName;

    @Column(name = "sectionName_hindi", length = 255)
    private String sectionNameHindi;

    @Enumerated(EnumType.STRING)
    @Column(name = "sectionPhase", nullable = false, length = 20)
    private SectionPhase sectionPhase;

    @Column(name = "isRequired", nullable = false)
    private Boolean isRequired = true;

    @Column(name = "displayOrder", nullable = false)
    private Integer displayOrder;

    @Column(name = "hasSubmitButton", nullable = false)
    private Boolean hasSubmitButton = false;

    @Column(name = "isEditable", nullable = false)
    private Boolean isEditable = false;

    /** Soft-delete flag: false means removed from its version. Never hard-deleted — historical
     *  section responses reference it. */
    @Column(name = "isActive", nullable = false)
    private Boolean isActive = true;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @Column(name = "updated_by", length = 100)
    private String updatedBy;

    @OneToMany(mappedBy = "formSection", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @ToString.Exclude
    private List<SectionQuestion> questions = new ArrayList<>();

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
}
