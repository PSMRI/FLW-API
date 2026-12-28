package com.iemr.flw.repo.iemr;

import com.iemr.flw.domain.iemr.IncentiveActivityDoc;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface IncentiveActivityDocRepo extends JpaRepository<IncentiveActivityDoc, Long> {

    List<IncentiveActivityDoc> findByIncentiveRecordIdOrderByIdAsc(Long incentiveRecordId);

    List<IncentiveActivityDoc> findByIncentiveRecordIdInOrderByIdAsc(Collection<Long> incentiveRecordIds);

    @Modifying
    @Query("DELETE FROM IncentiveActivityDoc d WHERE d.incentiveRecordId = :recordId")
    int deleteByRecord(@Param("recordId") Long recordId);

    /** Deletes the documents copied from the form, keeping those uploaded on the incentive (source = upload). */
    @Modifying
    @Query("DELETE FROM IncentiveActivityDoc d WHERE d.incentiveRecordId = :recordId "
            + "AND (d.sourceTable IS NULL OR d.sourceTable <> :upload)")
    int deleteFormDocs(@Param("recordId") Long recordId, @Param("upload") String upload);
}
