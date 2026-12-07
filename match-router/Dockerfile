FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
# copia o repositório inteiro: o maven quebra se faltar algum módulo do pom raiz
COPY . .
RUN mvn -q -DskipTests -pl match-router -am package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/match-router/target/match-router-1.0-SNAPSHOT.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-cp", "app.jar", "br.edu.ifg.matchmaking.router.RouterApplication"]
