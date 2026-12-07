# =============================================================================
# 万象智合 OmniSynth 服务端镜像
# -----------------------------------------------------------------------------
# 构建：mvn clean package -DskipTests
#       docker build -t omnisynth-server:2.0.0 .
# 运行：docker run -e SPRING_PROFILES_ACTIVE=prod \
#        -e SPRING_DATASOURCE_URL=jdbc:mysql://mysql:3306/omnisynth?... \
#        -e SPRING_DATASOURCE_USERNAME=omnisynth -e SPRING_DATASOURCE_PASSWORD=*** \
#        -p 8080:8080 omnisynth-server:2.0.0
# =============================================================================
FROM eclipse-temurin:17-jre

WORKDIR /app
COPY target/omnisynth-server-2.0.0-SNAPSHOT.jar app.jar

# 生产默认 profile；时区与 JVM 内存可按部署规格覆盖
ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-Xms512m -Xmx1024m -Duser.timezone=Asia/Shanghai" \
    TZ=Asia/Shanghai

EXPOSE 8080
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
