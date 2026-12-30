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
package com.iemr.flw.repo.iemr;

import com.iemr.flw.domain.iemr.FormSection;
import com.iemr.flw.masterEnum.SectionPhase;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Repository for form sections.
 * Each section belongs to one FormVersion via the version_id FK.
 */
@Repository
public interface FormSectionRepo extends JpaRepository<FormSection, Long> {

    List<FormSection> findByFormVersion_VersionIdOrderByDisplayOrderAsc(Long versionId);

    /** Read-path variant excluding removed (isActive=false) sections. */
    List<FormSection> findByFormVersion_VersionIdAndIsActiveTrueOrderByDisplayOrderAsc(Long versionId);

    Optional<FormSection> findByFormVersion_VersionIdAndSectionUuid(Long versionId, String sectionUuid);

    Optional<FormSection> findTopByFormVersion_VersionIdOrderByDisplayOrderDesc(Long versionId);

    /** Shifts displayOrder by delta for every section in [from, to] within a version — used to make room for/close a gap around an inserted or moved sibling. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE FormSection s SET s.displayOrder = s.displayOrder + :delta " +
           "WHERE s.formVersion.versionId = :versionId AND s.displayOrder BETWEEN :from AND :to")
    void shiftDisplayOrder(@Param("versionId") Long versionId, @Param("from") int from,
                           @Param("to") int to, @Param("delta") int delta);

    /**
     * versionNumber → number of sections of that phase, for every version of the form. When several rows share a
     * version number, only the newest (highest versionId) counts - the row ResponseDefinitionResolver.load uses.
     */
    @Query("SELECT fs.formVersion.versionNumber, COUNT(fs) FROM FormSection fs " +
           "WHERE fs.formVersion.dynamicForm.formUuid = :formUuid " +
           "AND fs.sectionPhase = :sectionPhase " +
           "AND fs.formVersion.versionId = (SELECT MAX(v.versionId) FROM FormVersion v " +
           "    WHERE v.dynamicForm = fs.formVersion.dynamicForm " +
           "    AND v.versionNumber = fs.formVersion.versionNumber) " +
           "GROUP BY fs.formVersion.versionNumber")
    List<Object[]> countByFormUuidAndSectionPhaseGroupByVersionNumber(@Param("formUuid") String formUuid,
                                                                      @Param("sectionPhase") SectionPhase sectionPhase);
}
