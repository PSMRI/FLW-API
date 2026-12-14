package com.iemr.flw.repo.iemr;

import com.iemr.flw.domain.iemr.BenVisitDetail;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;

@Repository
public interface BenVisitDetailsRepo extends JpaRepository<BenVisitDetail, Long> {

    List<BenVisitDetail> findByBeneficiaryRegId(Long benRegID);

    @Query("SELECT v FROM BenVisitDetail v WHERE v.beneficiaryRegId = :benRegID " +
           "AND v.visitCategory = 'Stop TB' " +
           "AND v.visitDateTime >= :dayStart AND v.visitDateTime < :dayEnd")
    BenVisitDetail findStopTBVisitForToday(@Param("benRegID") Long benRegID,
                                           @Param("dayStart") Timestamp dayStart,
                                           @Param("dayEnd") Timestamp dayEnd);

    @Query("SELECT COUNT(v) FROM BenVisitDetail v WHERE v.beneficiaryRegId = :benRegID " +
           "AND v.visitCategory = 'Stop TB'")
    Integer countStopTBVisits(@Param("benRegID") Long benRegID);

    // STOP-798: checks that a visitCode sent back by the TBMJA app is a live Stop TB visit of
    // this beneficiary (it may have been removed by a duplicate cleanup, or belong to someone else).
    @Query("SELECT COUNT(v) FROM BenVisitDetail v WHERE v.beneficiaryRegId = :benRegID " +
           "AND v.visitCode = :visitCode AND v.visitCategory = 'Stop TB' " +
           "AND (v.deleted = false OR v.deleted IS NULL)")
    Long countStopTBVisitByVisitCode(@Param("benRegID") Long benRegID, @Param("visitCode") Long visitCode);

    @Transactional
    @Modifying
    @Query("UPDATE BenVisitDetail v SET v.vanSerialNo = v.benVisitId WHERE v.benVisitId = :id")
    void updateVanSerialNo(@Param("id") Long id);
}
