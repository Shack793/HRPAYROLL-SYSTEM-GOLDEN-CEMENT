package com.pms.finance.staff.internal;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Where people's sign-ins live (Keycloak). The staff rules are written against this interface so they
 * can be tested without a running identity server.
 */
interface IdentityDirectory {

    /** Every person in the realm, service accounts excluded. */
    List<Person> people();

    /** The people whose attribute {@code name} is exactly {@code value} (a distributor's sign-ins by customer_id). */
    default List<Person> withAttribute(String name, String value) {
        return people().stream().filter(p -> value.equals(p.attribute(name))).toList();
    }

    Optional<Person> person(String id);

    /** The person whose e-mail is exactly {@code email} (case ignored), service accounts excluded. */
    default Optional<Person> byEmail(String email) {
        return people().stream().filter(p -> p.email() != null && p.email().equalsIgnoreCase(email)).findFirst();
    }

    /** For each of {@code roles}, the ids of the people who hold it. */
    Map<String, Set<String>> members(Collection<String> roles);

    Set<String> rolesOf(String id);

    String create(NewPerson person);

    /** Name, email, enabled flag, required actions and attributes, as given. */
    void update(Person person);

    void grant(String id, Collection<String> roles);

    void revoke(String id, Collection<String> roles);

    void delete(String id);

    void setPassword(String id, String password, boolean temporary);

    /** E-mails the person a link to complete {@code actions} (for example choose a password). */
    void sendActionsEmail(String id, List<String> actions, int lifespanSeconds);

    List<Credential> credentials(String id);

    void deleteCredential(String id, String credentialId);

    List<Session> sessions(String id);

    void signOut(String id);

    Lockout lockout(String id);

    void unlock(String id);

    /** Sign-in events of the given types (LOGIN, LOGIN_ERROR, ...) at or after {@code since}, newest first. */
    List<SignInEvent> events(Collection<String> types, Instant since, int max);

    /** Changes made through the identity server's own admin console or API (role mappings, users). */
    List<AdminChange> adminChanges(Instant since, int max);

    /** The id of the service account this application acts as, so its own changes can be told apart. */
    String selfId();

    record Person(String id, String username, String firstName, String lastName, String email, boolean enabled,
                  Instant createdAt, List<String> requiredActions, Map<String, List<String>> attributes, boolean totp) {

        Person with(String firstName, String lastName, String email, boolean enabled, List<String> requiredActions,
                    Map<String, List<String>> attributes) {
            return new Person(id, username, firstName, lastName, email, enabled, createdAt, requiredActions, attributes, totp);
        }

        String attribute(String name) {
            List<String> v = attributes == null ? null : attributes.get(name);
            return v == null || v.isEmpty() ? null : v.getFirst();
        }
    }

    record NewPerson(String username, String firstName, String lastName, String email, boolean enabled,
                     List<String> requiredActions, Map<String, List<String>> attributes, String password, boolean temporary) {
    }

    record Credential(String id, String type, String label, Instant createdAt) {
    }

    record Session(String id, String ipAddress, Instant started, Instant lastAccess, List<String> clients) {
    }

    record Lockout(boolean locked, int failures, Instant lastFailure, String lastIp) {
    }

    record SignInEvent(String type, String userId, String username, Instant time, String ip, String error) {
    }

    record AdminChange(Instant time, String operation, String resourceType, String resourcePath, String byClientId,
                       String byUserId, String ip) {
    }
}
