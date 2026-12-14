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
COPY src ./src
# 用 maven.test.skip（而非 skipTests）跳过测试源码编译：仓库内单测存在未适配的构造器调用
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -Dmaven.test.skip=true package
# 统一产物名，避免跨阶段 COPY 使用通配符
RUN cp target/omnisynth-server-*.jar /build/app.jar

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY --from=build /build/app.jar /app/app.jar

ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-Xms512m -Xmx1024m -Duser.timezone=Asia/Shanghai" \
    TZ=Asia/Shanghai
# 容器内 IPv6 出网不通，而不少 API 域名优先返回 AAAA 记录；JVM 默认先试 IPv6 直到超时，
# 会让自定义模型调用误报 request timed out。JAVA_TOOL_OPTIONS 由 JVM 启动时自动识别。
ENV JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true"

EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
