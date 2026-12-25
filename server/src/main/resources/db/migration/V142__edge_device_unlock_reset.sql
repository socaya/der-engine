-- PR-D2: admin-initiated device-unlock reset.
--
-- When a CHW gets locked out of the native client (5 wrong PIN
-- attempts -> 10-minute cooldown, see Android DeviceAuthRepository)
-- and the operator can reach the DER server, an admin can clear the
-- lockout remotely instead of waiting out the cooldown. The admin
-- UI's Devices screen posts to /edge-api/v1/devices/{id}/unlock-reset;
-- this column timestamps the last such reset. The handheld polls
-- its own device row on reconnect and clears local lockout state
-- whenever this timestamp advances past its last-seen value.
--
-- Nullable because every existing row predates PR-D2 and has
-- nothing to reset.

SET search_path = der, public;

ALTER TABLE der.edge_device
    ADD COLUMN IF NOT EXISTS unlock_reset_at TIMESTAMPTZ NULL;

COMMENT ON COLUMN der.edge_device.unlock_reset_at IS
    'Timestamp of the most recent admin-initiated unlock reset '
    '(PR-D2). The native client polls this on reconnect and clears '
    'its local PIN lockout counter when the value advances.';
