package com.iemr.flw.repo.iemr;

import com.iemr.flw.domain.iemr.IFAFormSubmissionData;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface IFAFormSubmissionRepository extends JpaRepository<IFAFormSubmissionData, Long> {

    List<IFAFormSubmissionData> findByUserId(Integer userName);

    long countByUserId(Integer userId);
    @Query("SELECT i FROM IFAFormSubmissionData i " +
            "WHERE i.userId = :userId " +
            "AND i.visitDate = :visitDate")
    List<IFAFormSubmissionData> findTodayData(
            @Param("userId") Integer userId,
            @Param("visitDate") String visitDate);

    /**
     * NATIONAL_IRON_PLUS (Assam) numerator: distinct women given iron tablets (ifa_provided = yes)
     * by the ASHA with a visit date in the month. visit_date is text (dd-MM-yyyy; yyyy-MM-dd read too).
     */
    @Query(value = """
            SELECT COUNT(DISTINCT d.beneficiary_id)
            FROM db_iemr.t_ifa_distribution_data d
            WHERE d.user_id = :userId
              AND LOWER(TRIM(d.ifa_provided)) IN ('yes', 'true', '1')
              AND COALESCE(STR_TO_DATE(d.visit_date, '%d-%m-%Y'), STR_TO_DATE(LEFT(d.visit_date, 10), '%Y-%m-%d'))
                  >= :monthStart
              AND COALESCE(STR_TO_DATE(d.visit_date, '%d-%m-%Y'), STR_TO_DATE(LEFT(d.visit_date, 10), '%Y-%m-%d'))
                  < :nextMonthStart
            """, nativeQuery = true)
    Long countWomenGivenIronInMonth(@Param("userId") Integer userId,
                                    @Param("monthStart") java.time.LocalDate monthStart,
                                    @Param("nextMonthStart") java.time.LocalDate nextMonthStart);
}
