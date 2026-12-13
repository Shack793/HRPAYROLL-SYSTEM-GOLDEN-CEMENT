-- Roles a system administrator gives in Manage Staff now apply at once, the finance manager and system
-- administrator roles included. The approval rule for them is retired so it no longer shows under
-- Approvals > Rules. Requests already waiting are closed by the API (it gives the roles in Keycloak).
DELETE FROM approvals.policies WHERE action_type = 'STAFF_ROLE_GRANT';
