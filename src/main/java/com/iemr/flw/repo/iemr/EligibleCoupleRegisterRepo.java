package com.iemr.flw.repo.iemr;

import com.iemr.flw.domain.iemr.EligibleCoupleRegister;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;

@Repository
public interface EligibleCoupleRegisterRepo extends JpaRepository<EligibleCoupleRegister, Long> {

    EligibleCoupleRegister findEligibleCoupleRegisterByBenId(Long benId);

    List<EligibleCoupleRegister> findByCreatedBy(String userName);

    long countByCreatedBy(String userName);

    @Query(" SELECT ecr FROM EligibleCoupleRegister ecr WHERE ecr.createdBy = :userId and ecr.createdDate >= :fromDate and ecr.createdDate <= :toDate")
    List<EligibleCoupleRegister> getECRegRecords(@Param("userId") String userId,
                                                 @Param("fromDate") Timestamp fromDate, @Param("toDate") Timestamp toDate);

    @Query(" SELECT ecr FROM EligibleCoupleRegister ecr WHERE ecr.createdBy = :userId")
    List<EligibleCoupleRegister> getECRegRecords(@Param("userId") String userId);

    /** NATIONAL_IRON_PLUS (Assam) denominator: eligible couples registered by the ASHA up to the month end. */
    @Query(value = "SELECT COUNT(DISTINCT ecr.ben_id) FROM db_iemr.t_eligible_couple_register ecr "
            + "WHERE ecr.created_by = :userName AND ecr.created_date < :nextMonthStart", nativeQuery = true)
    Long countEligibleCouplesUpTo(@Param("userName") String userName,
                                  @Param("nextMonthStart") java.time.LocalDate nextMonthStart);
}
