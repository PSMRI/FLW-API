package com.iemr.flw.repo.identity;

import com.iemr.flw.domain.identity.HouseholdMigrationLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface HouseholdMigrationLogRepo extends JpaRepository<HouseholdMigrationLog, Long> {

    /** Status changes of one household, newest first. */
    @Query("SELECT l FROM HouseholdMigrationLog l WHERE l.houseoldId = :houseoldId "
            + "ORDER BY l.changedDate DESC, l.migrationLogID DESC")
    List<HouseholdMigrationLog> getByHouseholdId(@Param("houseoldId") Long houseoldId);
}
