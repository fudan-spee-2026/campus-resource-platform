# M1 座位预约服务镜像（多阶段：Maven 构建 → JRE 运行）
# 构建上下文必须为仓库根目录：docker build -f services/m1-reservation/Dockerfile .
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY common/ common/
COPY services/ services/
RUN ./mvnw -B -ntp -pl services/m1-reservation -am -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/services/m1-reservation/target/*.jar app.jar
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
