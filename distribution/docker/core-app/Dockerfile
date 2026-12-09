# core-app image skeleton (XQ-P0-02). Multi-arch: linux/amd64, linux/arm64.
# The Spring Boot jar is added once core-app exists (copy to /opt/buddyai/core-app.jar and
# change CMD to ["-jar", "/opt/buddyai/core-app.jar"]). Data dir is ~/.buddyai of the app user.
FROM eclipse-temurin:25-jre@sha256:dfc3c9a1ed9f76349636383b3d207457dbf79738a392d6318a02a4f893931658

RUN groupadd --system --gid 10001 buddyai \
 && useradd --system --uid 10001 --gid buddyai --create-home --home-dir /home/buddyai --shell /usr/sbin/nologin buddyai \
 && mkdir -p /opt/buddyai /home/buddyai/.buddyai \
 && chown -R buddyai:buddyai /opt/buddyai /home/buddyai

USER 10001:10001
WORKDIR /opt/buddyai
ENV HOME=/home/buddyai
VOLUME ["/home/buddyai/.buddyai"]

ENTRYPOINT ["java"]
CMD ["-version"]
