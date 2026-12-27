FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
COPY buildSrc buildSrc
COPY core core
COPY service service
COPY storm storm
RUN ./gradlew --no-daemon :service:bootJar :storm:installDist

FROM eclipse-temurin:21-jre-alpine
RUN adduser -D -u 10001 app
COPY --from=build /src/service/build/libs/service.jar /app/service.jar
COPY --from=build /src/storm/build/install/storm /app/storm
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "/app/service.jar"]
