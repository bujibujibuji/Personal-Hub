FROM maven:3.9-eclipse-temurin-17-alpine AS build
WORKDIR /workspace
# 原先 384m 堆在代码量翻倍后（计划/日常/文件模块）容易把容器内 javac 逼到 OOM，放宽到 1g。
ENV MAVEN_OPTS="-Xmx1g -XX:MaxMetaspaceSize=320m"
COPY backend/pom.xml ./pom.xml
# Maven Central 会对 GitHub Actions 出口 IP 限流（HTTP 429）；层缓存超过 7 天不用就过期，
# 全量重新下载很容易撞上。用 buildx cache mount 持久化本地仓库 + 失败后间隔重试。
RUN --mount=type=cache,target=/root/.m2 \
    for i in 1 2 3 4 5; do \
      echo "dependency:go-offline 第 $i 次尝试"; \
      mvn -q -DskipTests dependency:go-offline && break; \
      if [ "$i" = "5" ]; then exit 1; fi; \
      sleep 30; \
    done
COPY backend/src ./src
RUN --mount=type=cache,target=/root/.m2 \
    for i in 1 2 3 4 5; do \
      echo "mvn package 第 $i 次尝试"; \
      mvn -q -DskipTests package && break; \
      if [ "$i" = "5" ]; then exit 1; fi; \
      sleep 30; \
    done

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S hub && adduser -S hub -G hub && mkdir -p /app/uploads/images /app/uploads/files && chown -R hub:hub /app
COPY --from=build --chown=hub:hub /workspace/target/*.jar /app/app.jar
USER hub
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+UseSerialGC"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
