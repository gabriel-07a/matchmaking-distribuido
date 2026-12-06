FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY engine-adapter engine-adapter
COPY contracts contracts
COPY common common
COPY match-router match-router
COPY matchmaker-engine matchmaker-engine
RUN mvn -q -DskipTests -pl match-router -am package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/match-router/target/match-router-1.0-SNAPSHOT.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-cp", "app.jar", "br.edu.ifg.matchmaking.router.RouterApplication"]
