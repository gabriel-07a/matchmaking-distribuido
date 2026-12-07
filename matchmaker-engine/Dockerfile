# imagem da engine, a mesma imagem roda como engine-0, engine-1 ou engine-2
# (quem muda é o ENGINE_ID q vem do yaml)
#
# build, rodando da RAIZ do repositório (precisa do pom pai e do contracts):
#   docker build -f matchmaker-engine/Dockerfile -t matchmaking-engine:v1 .
#
# são dois estágios: o primeiro tem o maven e compila, o segundo só tem o java
# e o jar, assim a imagem final fica bem menor e sem o código fonte

# ---------------------------------------------------------------- 1 compila
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app

# copia o repositório inteiro e não módulo por módulo, pq o maven quebra se faltar
# algum módulo listado no pom raiz (o .dockerignore tira target/, .git etc)
COPY . .

# -pl matchmaker-engine -am = compila a engine e o q ela usa (o contracts)
# o cache guarda as dependências baixadas entre um build e outro, sem ele
# todo build baixava o gRPC inteiro de novo
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -DskipTests -pl matchmaker-engine -am package

# ---------------------------------------------------------------- 2 roda
FROM eclipse-temurin:21-jre
WORKDIR /app

# o jar "-all" é o q tem todas as dependências dentro (feito pelo shade no pom)
COPY --from=build /app/matchmaker-engine/target/matchmaker-engine-1.0-SNAPSHOT-all.jar app.jar

# valores padrão, o yaml do k8s sobrescreve (principalmente o ENGINE_ID)
ENV ENGINE_ID=engine-0 \
    ENGINE_PORTA=9090 \
    CLUSTER_SIZE=3

# porta do gRPC, o router e as outras engines (replicação e heartbeat) usam a mesma
EXPOSE 9090

# MaxRAMPercentage faz o java respeitar o limite de memória do container,
# senão ele olha a memória da máquina toda e pode ser morto pelo k8s (OOMKilled)
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
