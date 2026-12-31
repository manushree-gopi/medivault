ALTER TABLE profile_access
	ADD COLUMN can_view BOOLEAN NOT NULL DEFAULT TRUE,
	ADD COLUMN can_download BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE profile_access
SET can_download = TRUE
WHERE role = 'OWNER';

ALTER TABLE profile_access
	DROP CONSTRAINT chk_profile_access_status,
	ADD CONSTRAINT chk_profile_access_status CHECK (status IN ('PENDING', 'ACTIVE', 'REVOKED'));

DROP INDEX uq_profile_access_active_account_profile;

CREATE UNIQUE INDEX uq_profile_access_active_or_pending_account_profile
	ON profile_access (profile_id, account_id)
	WHERE status IN ('ACTIVE', 'PENDING');
