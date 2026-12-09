#!/bin/sh
# Run inside the cn-p0-01-tdlib image: builds libtdjni.so + generated TdApi.java (official example/java
# procedure), compiles LoadCheck and runs it. Mount docker/LoadCheck.java at /check/LoadCheck.java.
set -e
ln -sfn /out /src/example/java/td
cd /src/example/java && mkdir -p build && cd build
cmake -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX:PATH=/out/jni -DTd_DIR:PATH=/out/lib/cmake/Td .. > /tmp/cm.log 2>&1 || { tail -20 /tmp/cm.log; exit 1; }
cmake --build . --target install -j4 2>&1 | tail -8
find /out/jni -name "*.so"
mkdir -p /tmp/classes
TDAPI=$(find /out/jni /src/example/java -name TdApi.java | head -1)
echo "TdApi: $TDAPI"
javac -d /tmp/classes "$TDAPI" /src/example/java/org/drinkless/tdlib/Client.java /check/LoadCheck.java
LIB=$(find /out/jni -name "libtdjni.so" | head -1)
echo "LIB=$LIB"
uname -m
ldd "$LIB" | head
java -version 2>&1 | head -1
java -cp /tmp/classes LoadCheck "$LIB"
