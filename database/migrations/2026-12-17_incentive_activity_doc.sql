use db_iemr;

-- Incentive documents: images / files uploaded on the form an incentive came from, kept with the
-- incentive record, the beneficiary id and the beneficiary name (one row per document).
-- Used to set incentive_activity_record.is_eligible and sent in the payment request. Safe to re-run.
CREATE TABLE IF NOT EXISTS `db_iemr`.`incentive_activity_doc` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `incentive_record_id` BIGINT NOT NULL,
    `activity_id` BIGINT DEFAULT NULL,
    `asha_id` INT DEFAULT NULL,
    `ben_id` BIGINT DEFAULT NULL,
    `ben_name` VARCHAR(255) DEFAULT NULL,
    `source_table` VARCHAR(64) DEFAULT NULL,
    `doc` LONGTEXT,
    `created_date` TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `IX_incentive_activity_doc_record` (`incentive_record_id`),
    KEY `IX_incentive_activity_doc_asha` (`asha_id`)
);
