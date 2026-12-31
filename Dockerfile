FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -q dependency:go-offline
COPY src src
RUN mvn -q package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/target/justkidding.jar /tmp/
# Starts the app once to save its loaded classes, so that it wakes up faster on Render.
# This has to be the same Java and the same jar path as in CMD, or the archive is ignored.
RUN java -Djarmode=tools -jar /tmp/justkidding.jar extract --destination . \
    && rm /tmp/justkidding.jar \
    && java -XX:ArchiveClassesAtExit=justkidding.jsa -Dspring.context.exit=onRefresh -jar justkidding.jar \
    && test -f justkidding.jsa
# Render only lets group 1000 read secret files.
USER nobody:1000
EXPOSE 8080
CMD ["java", "-XX:SharedArchiveFile=justkidding.jsa", "-jar", "justkidding.jar"]
