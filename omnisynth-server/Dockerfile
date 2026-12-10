# =============================================================================
# 万象智合 OmniSynth 服务端镜像（v2.1.0+）
# -----------------------------------------------------------------------------
# 多阶段构建：本镜像可在只装有 Docker 的服务器上直接构建，无需预装 JDK/Maven。
#   docker build -t omnisynth-server:2.1.0 ./omnisynth-server
# 构建产物由 Maven 依 pom.xml 版本生成（当前为 omnisynth-server-2.1.0.jar），
# 用通配符复制，后续版本升级无需改动本文件。
# =============================================================================
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:17-jre-jammy
ARG JAR_FILE=target/omnisynth-server-*.jar
WORKDIR /app
COPY --from=build ${JAR_FILE} app.jar

ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-Xms512m -Xmx1024m -Duser.timezone=Asia/Shanghai" \
    TZ=Asia/Shanghai

EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
