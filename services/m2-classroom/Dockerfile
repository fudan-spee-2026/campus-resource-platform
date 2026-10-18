# M2 整教室审批服务镜像（多阶段：Maven 构建 → JRE 运行）
# 构建上下文必须为仓库根目录：docker build -f services/m2-classroom/Dockerfile .
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY common/ common/
COPY services/ services/
RUN ./mvnw -B -ntp -pl services/m2-classroom -am -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/services/m2-classroom/target/*.jar app.jar
EXPOSE 8082
ENTRYPOINT ["java", "-jar", "app.jar"]
