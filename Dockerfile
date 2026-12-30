# syntax=docker/dockerfile:1

# ---- 构建阶段：JDK 17 + Maven 打包 ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# 先拷贝 pom 预下载依赖，利用层缓存（源码变更时不必重新拉依赖）
COPY pom.xml ./
COPY web-crawler-flow-api/pom.xml web-crawler-flow-api/
COPY web-crawler-flow-core/pom.xml web-crawler-flow-core/
COPY web-crawler-flow-web/pom.xml web-crawler-flow-web/
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q dependency:go-offline -DskipTests || true

COPY web-crawler-flow-api/src web-crawler-flow-api/src
COPY web-crawler-flow-core/src web-crawler-flow-core/src
COPY web-crawler-flow-web/src web-crawler-flow-web/src
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B clean package -DskipTests

# ---- 运行阶段：仅 JRE 17 ----
FROM eclipse-temurin:17-jre
WORKDIR /app

# curl 供健康检查使用；以非 root 用户运行
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --home /app --shell /usr/sbin/nologin app \
 && mkdir -p /app/artifacts \
 && chown app:app /app /app/artifacts

COPY --from=build --chown=app:app /build/web-crawler-flow-web/target/web-crawler-flow.jar /app/web-crawler-flow.jar

USER app
EXPOSE 8088

# 数据库连接通过环境变量注入（见 docker-compose.yml / README）
ENV DB_URL="jdbc:mysql://localhost:3306/crawlerflow?useSSL=false&allowPublicKeyRetrieval=true&useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai" \
    DB_USERNAME=root \
    DB_PASSWORD="" \
    JAVA_OPTS=""

HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
    CMD curl -fsS http://127.0.0.1:8088/ > /dev/null || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/web-crawler-flow.jar"]
