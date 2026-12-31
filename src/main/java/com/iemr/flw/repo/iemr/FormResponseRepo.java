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

import com.iemr.flw.domain.iemr.FormResponse;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;

/**
 * Repository for form-level responses.
 *
 * @author Piramal Swasthya
 */
@Repository
public interface FormResponseRepo extends JpaRepository<FormResponse, Long> {

    List<FormResponse> findByBeneficiaryIdAndFormUuid(Long beneficiaryId, String formUuid);

    List<FormResponse> findByBeneficiaryIdAndFormUuidAndVersionNumber(Long beneficiaryId, String formUuid,
                                                                      Integer versionNumber);

    @Query("SELECT r FROM FormResponse r WHERE r.formUuid = :formUuid AND r.status IN :statuses")
    List<FormResponse> findByFormUuidAndStatusIn(@Param("formUuid") String formUuid,
                                                 @Param("statuses") List<String> statuses);

    @Query("SELECT r FROM FormResponse r WHERE r.formUuid = :formUuid AND r.status IN :statuses " +
           "AND r.beneficiaryId IN (SELECT b.beneficiaryID FROM BenFlowStatus b WHERE b.deleted = false " +
           "AND (:villageId IS NULL OR b.villageID = :villageId) " +
           "AND (:providerServiceMapId IS NULL OR b.providerServiceMapId = :providerServiceMapId))")
    List<FormResponse> findByFormUuidAndStatusInFiltered(@Param("formUuid") String formUuid,
                                                        @Param("statuses") List<String> statuses,
                                                        @Param("villageId") Integer villageId,
                                                        @Param("providerServiceMapId") Integer providerServiceMapId);

    @Query("SELECT r FROM FormResponse r WHERE r.formUuid = :formUuid " +
           "AND r.beneficiaryId IN (SELECT b.beneficiaryID FROM BenFlowStatus b WHERE b.deleted = false " +
           "AND (:villageId IS NULL OR b.villageID = :villageId) " +
           "AND (:providerServiceMapId IS NULL OR b.providerServiceMapId = :providerServiceMapId))")
    List<FormResponse> findByFormUuidFiltered(@Param("formUuid") String formUuid,
                                            @Param("villageId") Integer villageId,
                                            @Param("providerServiceMapId") Integer providerServiceMapId);

    @Query("SELECT r.beneficiaryId FROM FormResponse r " +
           "WHERE r.beneficiaryId IN :benIds " +
           "AND r.formUuid = :formUuid " +
           "AND r.status = :status")
    List<Long> findCounselledBenIds(@Param("benIds") List<Long> benIds,
                                    @Param("formUuid") String formUuid,
                                    @Param("status") String status);

    @Query("SELECT r FROM FormResponse r "
         + "WHERE r.formUuid IN :formUuids "
         + "AND r.status = 'SUBMITTED' "
         + "AND r.lastFollowUpAt >= :windowStart "
         + "AND r.lastFollowUpAt < :windowEnd")
    List<FormResponse> findPendingFollowUps(
            @Param("formUuids") List<String> formUuids,
            @Param("windowStart") Timestamp windowStart,
            @Param("windowEnd") Timestamp windowEnd);

    // See SectionResponseRepo.updateVanSerialNo for why this is a targeted UPDATE, not a
    // second full-entity save.
    @Modifying
    @Query("UPDATE FormResponse f SET f.vanSerialNo = :vanSerialNo WHERE f.responseId = :id")
    void updateVanSerialNo(@Param("id") Long id, @Param("vanSerialNo") Long vanSerialNo);
}
