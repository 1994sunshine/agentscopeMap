# ============================================================
# Stage 1: Build Spring Boot Fat JAR with Maven + JDK 21
# ============================================================
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder

WORKDIR /build

# 优先拷贝 pom.xml 利用构建层缓存预下载依赖
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

# 拷贝源码并打包（测试建议在 CI 阶段单独运行）
COPY src ./src
RUN mvn -B clean package -DskipTests \
    && find target -maxdepth 1 -type f -name '*.jar' ! -name '*-sources.jar' ! -name '*.original' -exec cp {} /build/app.jar \;

# ============================================================
# Stage 2: Minimal Runtime Image (Temurin 21 JRE Alpine)
# ============================================================
FROM eclipse-temurin:21-jre-alpine AS runtime

WORKDIR /app

# 安装 curl（用于容器健康检查）与时区数据，创建非 root 运行用户并预建日志目录
RUN apk add --no-cache curl tzdata \
    && cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime \
    && echo "Asia/Shanghai" > /etc/timezone \
    && addgroup -S appgroup \
    && adduser -S appuser -G appgroup \
    && mkdir -p /app/logs \
    && chown -R appuser:appgroup /app

COPY --from=builder --chown=appuser:appgroup /build/app.jar /app/app.jar

USER appuser

ENV SERVER_PORT=9090 \
    LOG_PATH=/app/logs \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"

EXPOSE 9090

HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=3 \
    CMD curl -fsS http://127.0.0.1:${SERVER_PORT}/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
