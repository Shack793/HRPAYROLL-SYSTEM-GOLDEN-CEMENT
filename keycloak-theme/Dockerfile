FROM golden-cement-3in1-keycloak:latest
USER root
RUN rm -rf /opt/keycloak/themes/pms
COPY pms /opt/keycloak/themes/pms
RUN chmod -R a+rX /opt/keycloak/themes/pms
USER 1000
