FROM maven:3.9-eclipse-temurin-17-alpine AS build
WORKDIR /workspace
# 原先 384m 堆在代码量翻倍后（计划/日常/文件模块）容易把容器内 javac 逼到 OOM，放宽到 1g。
ENV MAVEN_OPTS="-Xmx1g -XX:MaxMetaspaceSize=320m"
COPY backend/pom.xml ./pom.xml
RUN mvn -q -DskipTests dependency:go-offline
COPY backend/src ./src
RUN mvn -q -DskipTests package

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S hub && adduser -S hub -G hub && mkdir -p /app/uploads/images /app/uploads/files && chown -R hub:hub /app
COPY --from=build --chown=hub:hub /workspace/target/*.jar /app/app.jar
USER hub
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+UseSerialGC"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
