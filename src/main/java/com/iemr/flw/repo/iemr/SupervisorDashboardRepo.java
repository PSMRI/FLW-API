package com.iemr.flw.repo.iemr;

import java.sql.Timestamp;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.iemr.flw.domain.iemr.IncentiveActivityRecord;

@Repository
public interface SupervisorDashboardRepo extends JpaRepository<IncentiveActivityRecord, Long> {

	// Get all ASHA userIDs mapped to a supervisor
	@Query(value = "SELECT DISTINCT asm.ashaUserID "
			+ "FROM asha_supervisor_mapping asm "
			+ "WHERE asm.supervisorUserID = :supervisorUserID "
			+ "AND asm.deleted = false", nativeQuery = true)
	List<Integer> getAshaIdsBySupervisor(@Param("supervisorUserID") Integer supervisorUserID);

	@Query(value = "SELECT DISTINCT usrm.FacilityID "
			+ "FROM m_UserServiceRoleMapping usrm "
			+ "WHERE usrm.UserID = :userID AND usrm.Deleted = false "
			+ "AND usrm.FacilityID IS NOT NULL", nativeQuery = true)
	List<Integer> getUserFacilityIDs(@Param("userID") Integer userID);

	// Get ASHAs with facility info for a supervisor
	@Query(value = "SELECT DISTINCT u.UserID, u.FirstName, u.LastName, "
			+ "COALESCE(u.EmployeeID,'') AS employeeID, "
			+ "f.FacilityID, f.FacilityName, "
			+ "COALESCE(ft.FacilityTypeName,'') AS facilityTypeName, "
			+ "COALESCE(u.ContactNo,'') AS mobile "
			+ "FROM asha_supervisor_mapping asm "
			+ "JOIN m_User u ON u.UserID = asm.ashaUserID "
			+ "JOIN m_facility f ON f.FacilityID = asm.facilityID "
			+ "LEFT JOIN m_facilitytype ft ON ft.FacilityTypeID = f.FacilityTypeID "
			+ "WHERE asm.supervisorUserID = :supervisorUserID "
			+ "AND asm.deleted = false AND u.Deleted = false AND f.Deleted = false", nativeQuery = true)
	List<Object[]> getAshasWithFacilityInfo(@Param("supervisorUserID") Integer supervisorUserID);


	@Query(value = "SELECT DISTINCT u.UserID, u.FirstName, u.LastName, "
			+ "COALESCE(u.EmployeeID,'') AS employeeID, "
			+ "f.FacilityID, f.FacilityName, "
			+ "COALESCE(ft.FacilityTypeName,'') AS facilityTypeName, "
			+ "COALESCE(u.ContactNo,'') AS mobile "
			+ "FROM m_UserServiceRoleMapping usrm "
			+ "JOIN m_User u ON u.UserID = usrm.UserID "
			+ "JOIN m_Role r ON r.RoleID = usrm.RoleID "
			+ "JOIN m_facility f ON f.FacilityID = usrm.FacilityID "
			+ "LEFT JOIN m_facilitytype ft ON ft.FacilityTypeID = f.FacilityTypeID "
			+ "WHERE usrm.FacilityID IN :facilityIDs "
			+ "AND r.RoleName = 'ASHA' "
			+ "AND usrm.Deleted = false AND u.Deleted = false AND f.Deleted = false", nativeQuery = true)
	List<Object[]> getAshaListByFacilities(@Param("facilityIDs") List<Integer> facilityIDs);

	@Query(value = """
    SELECT asm.supervisorUserID
    FROM asha_supervisor_mapping asm
    WHERE asm.ashaUserID = :ashaUserID
      AND asm.deleted = false
    LIMIT 1
    """, nativeQuery = true)
	Integer getSupervisorUserIdByAshaId(@Param("ashaUserID") Integer ashaUserID);

	// Unclaimed incentive count per ASHA

	@Query(value = "SELECT iar.asha_id, "
			+ "COUNT(*) AS unclaimedCount "
			+ "FROM incentive_activity_record iar "
			+ "WHERE iar.asha_id IN (:ashaIds) "
			+ "AND iar.created_date >= :startDate "
			+ "AND iar.created_date < :endDate "
			+ "AND iar.approval_status = 102 "
			+ "AND iar.is_default_activity = true "
			+ "AND (iar.is_claimed = false OR iar.is_claimed IS NULL) "
			+ "GROUP BY iar.asha_id",
			nativeQuery = true)
	List<Object[]> getDefaultUnclaimedCountByAshaIds(
			@Param("ashaIds") List<Integer> ashaIds,
			@Param("startDate") Timestamp startDate,
			@Param("endDate") Timestamp endDate
	);
	@Query(value = "SELECT iar.asha_id, "
			+ "COUNT(*) AS unclaimedCount "
			+ "FROM incentive_activity_record iar "
			+ "WHERE iar.asha_id IN (:ashaIds) "
			+ "AND iar.created_date >= :startDate "
			+ "AND iar.created_date < :endDate "
			+ "AND iar.approval_status = 102 "
			+ "AND (iar.is_claimed = false OR iar.is_claimed IS NULL) "
			+ "GROUP BY iar.asha_id",
			nativeQuery = true)
	List<Object[]> getUnclaimedCountByAshaIds(
			@Param("ashaIds") List<Integer> ashaIds,
			@Param("startDate") Timestamp startDate,
			@Param("endDate") Timestamp endDate
	);


	@Query(value = "SELECT COUNT(*) " +
			"FROM incentive_activity_record iar " +
			"WHERE iar.asha_id = :ashaId " +
			"AND iar.created_date >= :startDate " +
			"AND iar.created_date < :endDate " +
			"AND (iar.is_claimed = false OR iar.is_claimed IS NULL)",
			nativeQuery = true)
	Long getUnclaimedCountByAshaId(
			@Param("ashaId") Integer ashaId,
			@Param("startDate") Timestamp startDate,
			@Param("endDate") Timestamp endDate);

	// Get facility details with geo names
	@Query(value = "SELECT DISTINCT f.FacilityID, f.FacilityName, "
			+ "COALESCE(s.StateName,'') AS stateName, "
			+ "COALESCE(d.DistrictName,'') AS districtName, "
			+ "COALESCE(b.BlockName,'') AS blockName, "
			+ "COALESCE(f.RuralUrban,'') AS ruralUrban, "
			+ "COALESCE(ft.FacilityTypeName,'') AS facilityTypeName "
			+ "FROM m_facility f "
			+ "LEFT JOIN m_state s ON s.StateID = f.StateID "
			+ "LEFT JOIN m_district d ON d.DistrictID = f.DistrictID "
			+ "LEFT JOIN m_districtblock b ON b.BlockID = f.BlockID "
			+ "LEFT JOIN m_facilitytype ft ON ft.FacilityTypeID = f.FacilityTypeID "
			+ "WHERE f.FacilityID IN :facilityIDs AND f.Deleted = false", nativeQuery = true)
	List<Object[]> getFacilityDetails(@Param("facilityIDs") List<Integer> facilityIDs);

	// Villages mapped to facilities
	@Query(value = "SELECT fvm.FacilityID, fvm.DistrictBranchID, dbm.VillageName "
			+ "FROM facility_village_mapping fvm "
			+ "JOIN m_DistrictBranchMapping dbm ON dbm.DistrictBranchID = fvm.DistrictBranchID "
			+ "WHERE fvm.FacilityID IN :facilityIDs AND fvm.Deleted = false", nativeQuery = true)
	List<Object[]> getVillagesForFacilities(@Param("facilityIDs") List<Integer> facilityIDs);

	// Incentive status counts per ASHA: verified, rejected, pending, total amount
	@Query(value = "SELECT iar.asha_id, "
			+ "COUNT(*) AS totalRecords, "
			+ "SUM(CASE WHEN iar.approval_status = 101 THEN 1 ELSE 0 END) AS verified, "
			+ "SUM(CASE WHEN iar.approval_status = 103 THEN 1 ELSE 0 END) AS rejected, "
			+ "SUM(CASE WHEN iar.approval_status = 102 THEN 1 ELSE 0 END) AS pending, "
			+ "SUM(CASE WHEN iar.approval_status IN (101, 105) THEN 1 ELSE 0 END) AS approved "
			+ "FROM incentive_activity_record iar "
			+ "WHERE iar.asha_id IN (:ashaIds) "
			+ "AND iar.created_date >= :startDate "
			+ "AND iar.is_claimed = true "
			+ "AND iar.created_date < :endDate "
			+ "GROUP BY iar.asha_id",
			nativeQuery = true)
	List<Object[]> getIncentiveStatusByAshaIds(
			@Param("ashaIds") List<Integer> ashaIds,
			@Param("startDate") Timestamp startDate,
			@Param("endDate") Timestamp endDate);



	@Query(value = "SELECT iar.asha_id, "
			+ "COUNT(*) AS totalRecords, "
			+ "SUM(CASE WHEN iar.approval_status = 101 THEN 1 ELSE 0 END) AS verified, "
			+ "SUM(CASE WHEN iar.approval_status = 103 THEN 1 ELSE 0 END) AS rejected, "
			+ "SUM(CASE WHEN iar.approval_status = 102 THEN 1 ELSE 0 END) AS pending, "
			+ "SUM(CASE WHEN iar.approval_status IN (102,105) THEN 1 ELSE 0 END) AS approved "
			+ "FROM incentive_activity_record iar "
			+ "WHERE iar.asha_id IN (:ashaIds) "
			+ "AND iar.created_date >= :startDate "
			+ "AND iar.is_claimed = true "
			+ "AND iar.created_date < :endDate "
			+ "GROUP BY iar.asha_id",
			nativeQuery = true)
	List<Object[]> getIncentiveStatusByAshaIdsForAnm(
			@Param("ashaIds") List<Integer> ashaIds,
			@Param("startDate") Timestamp startDate,
			@Param("endDate") Timestamp endDate);

	@Query(value = "SELECT iar.asha_id, "
			+ "COUNT(*) AS totalRecords, "
			+ "SUM(CASE WHEN iar.approval_status = 101 THEN 1 ELSE 0 END) AS verified, "
			+ "SUM(CASE WHEN iar.approval_status = 103 THEN 1 ELSE 0 END) AS rejected, "
			+ "SUM(CASE WHEN iar.approval_status = 102 THEN 1 ELSE 0 END) AS pending, "
			+ "SUM(CASE WHEN iar.approval_status IN (101, 105) THEN 1 ELSE 0 END) AS approved "
			+ "FROM incentive_activity_record iar "
			+ "WHERE iar.asha_id IN (:ashaIds) "
			+ "AND iar.created_date >= :startDate "
			+ "AND iar.is_claimed = true "
			+ "AND iar.is_default_activity = true "
			+ "AND iar.is_default_activity = true "
			+ "AND iar.is_approved = false "
			+ "AND iar.created_date < :endDate "
			+ "GROUP BY iar.asha_id",
			nativeQuery = true)
	List<Object[]> getDefaultIncentiveStatusByAshaIds(
			@Param("ashaIds") List<Integer> ashaIds,
			@Param("startDate") Timestamp startDate,
			@Param("endDate") Timestamp endDate);

	// Assam ASHA Supervisor: default (not yet approved) + all non-default activities.
	@Query(value = "SELECT iar.asha_id, "
			+ "COUNT(*) AS totalRecords, "
			+ "SUM(CASE WHEN iar.approval_status = 101 THEN 1 ELSE 0 END) AS verified, "
			+ "SUM(CASE WHEN iar.approval_status = 103 THEN 1 ELSE 0 END) AS rejected, "
			+ "SUM(CASE WHEN iar.approval_status = 102 THEN 1 ELSE 0 END) AS pending, "
			+ "SUM(CASE WHEN iar.approval_status IN (101, 105) THEN 1 ELSE 0 END) AS approved "
			+ "FROM incentive_activity_record iar "
			+ "WHERE iar.asha_id IN (:ashaIds) "
			+ "AND iar.created_date >= :startDate "
			+ "AND iar.is_claimed = true "
			+ "AND ((iar.is_default_activity = true AND iar.is_approved = false) "
			+ "     OR iar.is_default_activity = false OR iar.is_default_activity IS NULL) "
			+ "AND iar.created_date < :endDate "
			+ "GROUP BY iar.asha_id",
			nativeQuery = true)
	List<Object[]> getAllIncentiveStatusByAshaIdsForSupervisor(
			@Param("ashaIds") List<Integer> ashaIds,
			@Param("startDate") Timestamp startDate,
			@Param("endDate") Timestamp endDate);


//	@Query(value = """
//    SELECT
//        iar.asha_id,
//        COUNT(*) AS totalRecords,
//
//        SUM(
//            CASE
//                WHEN iar.approval_status = 101
//                     OR (
//                         iar.approval_status = 105
//                         AND iar.is_approved = true
//                     )
//                THEN 1 ELSE 0
//            END
//        ) AS verified,
//
//        SUM(
//            CASE
//                WHEN iar.approval_status = 103
//                THEN 1 ELSE 0
//            END
//        ) AS rejected,
//
//        SUM(
//            CASE
//                WHEN iar.approval_status = 102
//                THEN 1 ELSE 0
//            END
//        ) AS pending,
//
//        SUM(
//            CASE
//                WHEN iar.approval_status IN (101, 105)
//                THEN 1 ELSE 0
//            END
//        ) AS approved
//
//    FROM incentive_activity_record iar
//
//    WHERE iar.asha_id IN (:ashaIds)
//      AND iar.created_date >= :startDate
//      AND iar.created_date < :endDate
//      AND iar.is_claimed = true
//      AND iar.is_default_activity = true
//
//    GROUP BY iar.asha_id
//    """,
//			nativeQuery = true)
//	List<Object[]> getDefaultIncentiveStatusByAshaIds(
//			@Param("ashaIds") List<Integer> ashaIds,
//			@Param("startDate") Timestamp startDate,
//			@Param("endDate") Timestamp endDate
	//);

	// Incentive activity history per ASHA (recent records)
	@Query(value = "SELECT iar.asha_id, iar.name AS activityName, "
			+ "iar.amount, iar.is_eligible, iar.created_date "
			+ "FROM incentive_activity_record iar "
			+ "WHERE iar.asha_id IN :ashaIds "
			+ "ORDER BY iar.created_date DESC", nativeQuery = true)
	List<Object[]> getIncentiveHistoryByAshaIds(@Param("ashaIds") List<Integer> ashaIds);

	// Supervisor user details
	@Query(value = "SELECT u.UserID, u.FirstName, u.LastName, "
			+ "COALESCE(u.AgentID,'') AS agentID, "
			+ "COALESCE(u.EmergencyContactNo,'') AS mobile, "
			+ "COALESCE(g.GenderName,'') AS gender "
			+ "FROM m_User u "
			+ "LEFT JOIN m_gender g ON g.GenderID = u.GenderID "
			+ "WHERE u.UserID = :userId AND u.Deleted = false", nativeQuery = true)
	List<Object[]> getSupervisorUserDetails(@Param("userId") Integer userId);
}