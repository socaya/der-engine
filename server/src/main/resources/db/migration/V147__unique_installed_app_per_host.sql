-- Enforce at most one installed app per (host_kind, app_key):
-- e.g., DER_ESM and DHIS2_IFRAME may each have their own 'capture' app,
-- while re-uploading or syncing the same app for the same host always
-- updates the existing row in place rather than creating duplicates.

WITH ranked AS (
    SELECT app_id,
           ROW_NUMBER() OVER (
               PARTITION BY host_kind, app_key
               ORDER BY enabled DESC, installed_at DESC, app_id DESC
           ) AS rn
    FROM der.installed_app
)
DELETE FROM der.installed_app
WHERE app_id IN (SELECT app_id FROM ranked WHERE rn > 1);

CREATE UNIQUE INDEX IF NOT EXISTS uq_installed_app_host_key
    ON der.installed_app (host_kind, app_key);
