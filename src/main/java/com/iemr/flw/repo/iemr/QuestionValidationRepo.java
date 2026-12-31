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

import com.iemr.flw.domain.iemr.QuestionValidation;
import com.iemr.flw.masterEnum.ValidationType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Repository for question validation rules.
 */
@Repository
public interface QuestionValidationRepo extends JpaRepository<QuestionValidation, Long> {

    List<QuestionValidation> findBySectionQuestion_QuestionId(Long questionId);

    /** No surrogate natural key on validations — matched by the (type, param) content tuple within a question. */
    Optional<QuestionValidation> findBySectionQuestion_QuestionIdAndValidationTypeAndValidationParam(
            Long questionId, ValidationType validationType, String validationParam);

    /**
     * Loads all validations for a set of questions in one query.
     * JOIN FETCH ensures sectionQuestion is hydrated so callers can group by questionId without extra queries.
     * Excludes removed (isActive=false) validations — used only by read paths; reconciliation matching
     * uses the natural-key finder above, which must see inactive rows too.
     */
    @Query("SELECT v FROM QuestionValidation v JOIN FETCH v.sectionQuestion "
            + "WHERE v.sectionQuestion.questionId IN :questionIds AND v.isActive = true")
    List<QuestionValidation> findByQuestionIds(@Param("questionIds") Collection<Long> questionIds);
}
