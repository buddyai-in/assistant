# Builds TDLib (JNI) on Linux. Nothing is installed on the host.
FROM eclipse-temurin:25-jdk
RUN apt-get update && apt-get install -y --no-install-recommends \
    make git zlib1g-dev libssl-dev gperf cmake g++ ca-certificates php-cli \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /src
RUN git clone --depth 1 https://github.com/tdlib/td.git . && git rev-parse HEAD > /src/TD_COMMIT
RUN mkdir build && cd build \
 && cmake -DCMAKE_BUILD_TYPE=Release -DTD_ENABLE_JNI=ON -DCMAKE_INSTALL_PREFIX:PATH=/out .. \
 && cmake --build . --target install -j4
RUN cp /src/TD_COMMIT /out/ && mkdir -p /out/java \
 && (find /src /out -name TdApi.java -o -name Client.java | grep -i drinkless | xargs -I{} cp {} /out/java/) ; \
    find /out -maxdepth 3 | head -50
