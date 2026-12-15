-- Utprerona (Assam): one-time data fix for Maternal Health S.No. 16
-- "ASHA incentive for ANC registration within 1st Trimester" (ANC_REGISTRATION_1ST_TRIM).
-- Before the API fix the record was dated on the LMP date and the duplicate check never matched,
-- so every ANC sync could add another record (duplicate amounts, wrong month).
-- Run step 1, review, then steps 2 and 3 in a transaction. Claimed records are never deleted or moved.
USE db_iemr;

DROP TEMPORARY TABLE IF EXISTS tmp_anc1_act;
CREATE TEMPORARY TABLE tmp_anc1_act AS
SELECT id FROM m_incentive_activity
WHERE activity_name = 'ANC_REGISTRATION_1ST_TRIM' AND group_name = 'MATERNAL HEALTH';

-- 1. Preview: beneficiaries with more than one record for the same ASHA
SELECT r.asha_id, r.ben_id, COUNT(*) AS records, SUM(r.is_claimed = 1) AS claimed,
       GROUP_CONCAT(r.id ORDER BY r.id) AS record_ids, GROUP_CONCAT(DATE(r.start_date) ORDER BY r.id) AS dates
FROM incentive_activity_record r JOIN tmp_anc1_act a ON a.id = r.activity_id
GROUP BY r.activity_id, r.asha_id, r.ben_id
HAVING COUNT(*) > 1;

START TRANSACTION;

-- 2. Keep one record per activity + ASHA + beneficiary (a claimed one if any, else the oldest);
--    delete the other, unclaimed, duplicates
DROP TEMPORARY TABLE IF EXISTS tmp_anc1_keep;
CREATE TEMPORARY TABLE tmp_anc1_keep AS
SELECT r.activity_id, r.asha_id, r.ben_id,
       COALESCE(MIN(CASE WHEN r.is_claimed = 1 THEN r.id END), MIN(r.id)) AS keep_id
FROM incentive_activity_record r JOIN tmp_anc1_act a ON a.id = r.activity_id
GROUP BY r.activity_id, r.asha_id, r.ben_id;

DELETE r FROM incentive_activity_record r
JOIN tmp_anc1_keep k ON k.activity_id = r.activity_id AND k.asha_id = r.asha_id AND k.ben_id = r.ben_id
WHERE r.id <> k.keep_id AND (r.is_claimed IS NULL OR r.is_claimed = 0);

-- 3. Re-date unclaimed records to the first ANC visit date (the month the incentive belongs to)
UPDATE incentive_activity_record r
JOIN tmp_anc1_act a ON a.id = r.activity_id
JOIN (SELECT v.ben_id, MIN(DATE(v.anc_date)) AS anc_day
      FROM t_anc_visit v WHERE v.anc_visit = 1 AND v.anc_date IS NOT NULL GROUP BY v.ben_id) v ON v.ben_id = r.ben_id
SET r.start_date = v.anc_day, r.end_date = v.anc_day, r.created_date = v.anc_day, r.updated_date = NOW()
WHERE (r.is_claimed IS NULL OR r.is_claimed = 0) AND DATE(r.start_date) <> v.anc_day;

COMMIT;
