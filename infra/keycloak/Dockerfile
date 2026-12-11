# syntax=docker/dockerfile:1.7
# Keycloak for production: an optimised build (PostgreSQL, health and metrics on the management port),
# the Golden Cement Ghana Ltd. sign-in theme, the blocked-password list and the production realm.
#   docker build -f infra/keycloak/Dockerfile -t golden-cement/keycloak infra/keycloak
FROM quay.io/keycloak/keycloak:26.8.2 AS build
ENV KC_DB=postgres \
    KC_HEALTH_ENABLED=true \
    KC_METRICS_ENABLED=true \
    KC_EVENT_METRICS_USER_ENABLED=true
COPY themes/pms /opt/keycloak/themes/pms
# Stamp the theme's own stylesheets and script with a fingerprint of the theme (see its theme.properties).
USER root
RUN v=$(cd /opt/keycloak/themes/pms && find . -type f -print0 | sort -z | xargs -0 sha256sum | sha256sum | cut -c1-12) \
    && sed -i "s/?v=dev/?v=$v/g" /opt/keycloak/themes/pms/login/theme.properties \
    && grep -q "pms.css?v=$v" /opt/keycloak/themes/pms/login/theme.properties
USER 1000
# Keycloak 26.8.2 bundles Guava 33.6.0 (CVE-2026-102554, high). 33.7.2 fixes it with the same packages, so it
# replaces the jar under the same name before the build re-indexes the libraries. Remove this once a Keycloak
# release bundles Guava 33.7.2 or later.
ADD --chmod=644 --checksum=sha256:b530942257fb935f8b2cfaa5f8eb5bd59c555fd8e8d01b8ce98912e077ea606c \
    https://repo1.maven.org/maven2/com/google/guava/guava/33.7.2-jre/guava-33.7.2-jre.jar \
    /opt/keycloak/lib/lib/main/com.google.guava.guava-33.6.0-jre.jar
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.2
COPY --from=build /opt/keycloak/ /opt/keycloak/
COPY keycloak.conf /opt/keycloak/conf/keycloak.conf
COPY password-blacklists/ /opt/keycloak/data/password-blacklists/
COPY realm-pms.prod.json /opt/keycloak/data/import/realm-pms.json
USER root
RUN chmod 644 /opt/keycloak/conf/keycloak.conf /opt/keycloak/data/import/realm-pms.json \
    && chmod -R a+rX /opt/keycloak/data/password-blacklists/ /opt/keycloak/themes/pms/
USER 1000
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
CMD ["start", "--optimized", "--import-realm"]
