-- PR-D2: grant the new DEVICES_UNLOCK_RESET authority to the ADMIN
-- built-in role so an operator holding the role can clear a native
-- client's PIN lockout via the DER admin UI.

SET search_path = der, public;

INSERT INTO role_authority (role_id, authority)
SELECT rd.role_id, 'der.devices.unlock-reset'
FROM role_definition rd
WHERE rd.builtin_key = 'ADMIN'
  AND NOT EXISTS (
      SELECT 1 FROM role_authority ra
      WHERE ra.role_id = rd.role_id
        AND ra.authority = 'der.devices.unlock-reset');
