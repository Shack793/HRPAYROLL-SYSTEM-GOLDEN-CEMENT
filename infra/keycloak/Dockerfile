# Keycloak for production: an optimised build (PostgreSQL, health and metrics on the management port),
# the Golden Cement Ghana Ltd. sign-in theme, the blocked-password list and the production realm.
#   docker build -f infra/keycloak/Dockerfile -t golden-cement/keycloak infra/keycloak
FROM quay.io/keycloak/keycloak:26.8.2 AS build
ENV KC_DB=postgres \
    KC_HEALTH_ENABLED=true \
    KC_METRICS_ENABLED=true \
    KC_EVENT_METRICS_USER_ENABLED=true
COPY themes/pms /opt/keycloak/themes/pms
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.2
COPY --from=build /opt/keycloak/ /opt/keycloak/
COPY keycloak.conf /opt/keycloak/conf/keycloak.conf
COPY password-blacklists/ /opt/keycloak/data/password-blacklists/
COPY realm-pms.prod.json /opt/keycloak/data/import/realm-pms.json
USER root
RUN chmod 644 /opt/keycloak/conf/keycloak.conf /opt/keycloak/data/import/realm-pms.json \
    && chmod -R a+rX /opt/keycloak/data/password-blacklists/
USER 1000
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
CMD ["start", "--optimized", "--import-realm"]
