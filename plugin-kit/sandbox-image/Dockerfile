# Skill-Builder sandbox image (XQ-P0-06 spike). Not part of the Maven reactor.
# Build:  docker build -f plugin-kit/sandbox-image/Dockerfile -t buddyai-sandbox:spike <plugin-dir>
#
# Stage 1 (build, has network): JDK 25 + JBang resolve dependencies and produce a portable
# jar + lib/ directory. Stage 2 (runtime): distroless Java 25 JRE, nonroot, no shell, no JBang
# (JBang needs javac to compile; compilation happens at build/staging time, never at run time).

# eclipse-temurin:25-jdk, pinned by digest
FROM eclipse-temurin@sha256:52caa0722fa695e3a66e032aaae9d3aac46662fdb8b63dfa81456050226eed75 AS build
ARG JBANG_VERSION=0.145.0
ARG JBANG_SHA256=c3f279d43b9054c8a64d56b1fb64ddc68aced6c0b3989a1c2ae9792f617a3557
RUN apt-get update && apt-get install -y --no-install-recommends unzip curl ca-certificates \
 && curl -fsSL -o /tmp/jbang.zip "https://github.com/jbangdev/jbang/releases/download/v${JBANG_VERSION}/jbang-${JBANG_VERSION}.zip" \
 && echo "${JBANG_SHA256}  /tmp/jbang.zip" | sha256sum -c - \
 && unzip -q /tmp/jbang.zip -d /opt && ln -s /opt/jbang-${JBANG_VERSION}/bin/jbang /usr/local/bin/jbang
WORKDIR /src
COPY Hello.java .
RUN JBANG_DIR=/tmp/jbang jbang export portable --force -O /out/plugin.jar Hello.java

# gcr.io/distroless/java25-debian13:nonroot, pinned by digest
FROM gcr.io/distroless/java25-debian13@sha256:4618e7a1a1f5177222985347e1ffd503076f6be5837b89c8fd02800bd8551bde
COPY --from=build --chown=10001:10001 /out/ /plugin/
USER 10001:10001
WORKDIR /plugin
ENTRYPOINT ["java", "-XX:+ExitOnOutOfMemoryError", "-jar", "/plugin/plugin.jar"]
