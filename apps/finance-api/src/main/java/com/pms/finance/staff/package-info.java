/**
 * Staff: who can sign in and what they may do. Creates, edits, suspends and deletes Keycloak users of
 * the realm, assigns the finance roles, resets passwords and second factors, and ends sessions. Every
 * change is checked here (no one can lock themselves out or remove the last administrator) and is
 * written to the audit trail. Keycloak remains the identity store; nothing about people is kept here.
 */
@ApplicationModule(displayName = "Staff")
package com.pms.finance.staff;

import org.springframework.modulith.ApplicationModule;
