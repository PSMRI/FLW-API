package com.iemr.flw.repo.identity;

import com.iemr.flw.domain.identity.RMNCHHouseHoldDetails;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.sql.Timestamp;
import java.util.List;

public interface HouseHoldRepo extends JpaRepository<RMNCHHouseHoldDetails, Long> {

    @Query(" SELECT t FROM RMNCHHouseHoldDetails t WHERE t.houseoldId =:houseoldId ")
    List<RMNCHHouseHoldDetails> getByHouseHoldID(@Param("houseoldId") long houseoldId);

    // FLW-1250: households registered by the ASHA, members or not (a Migrant household can be
    // saved with 0 of its members registered), Migrant Out ones included.
    @Query("SELECT t FROM RMNCHHouseHoldDetails t WHERE t.createdBy = :userName "
            + "AND (t.deleted IS NULL OR t.deleted = false) ORDER BY t.houseHoldDetailsId")
    Page<RMNCHHouseHoldDetails> getHouseholdsByUser(@Param("userName") String userName, Pageable pageable);

    /** As getHouseholdsByUser, changed (LastModDate) within the dates: for incremental sync. */
    @Query("SELECT t FROM RMNCHHouseHoldDetails t WHERE t.createdBy = :userName "
            + "AND (t.deleted IS NULL OR t.deleted = false) AND t.lastModDate >= :fromDate AND t.lastModDate <= :toDate "
            + "ORDER BY t.houseHoldDetailsId")
    Page<RMNCHHouseHoldDetails> getHouseholdsByUserWithinDates(@Param("userName") String userName,
            @Param("fromDate") Timestamp fromDate, @Param("toDate") Timestamp toDate, Pageable pageable);

    /** Members registered in a household (the "2" of "2/4 Members Registered"). */
    @Query(value = "SELECT COUNT(*) FROM db_identity.i_beneficiarydetails_rmnch b WHERE b.houseoldId = :houseoldId "
            + "AND (b.Deleted IS NULL OR b.Deleted = 0)", nativeQuery = true)
    long countRegisteredMembers(@Param("houseoldId") Long houseoldId);
}
