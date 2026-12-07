package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.engine.domain.MatchmakingConfig;
import io.grpc.Server;
import io.grpc.ServerBuilder;

/**
 * Ponto de entrada da engine (é aqui q a engine começa com a main que vai rodar dentro do container)
 * Ordem de inicialização
 *   1 lê a configuração das variáveis de ambiente;
 *   2 cria a central de eventos e o estado da engine (grupos e filas);
 *   3 sobe o servidor gRPC na porta configurada;
 *   4 liga a varredura de pareamento;
 *   5 fica esperando até o processo ser encerrado.
 * cada engine (prata, ouro, diamante) vai rodar um engine server e as outras classes separadamente com gRPCs diferentes
 * Para rodar local é
 *   mvn -pl matchmaker-engine -am package
 *   ENGINE_ID=engine-0 ENGINE_PORTA=9090 java -jar matchmaker-engine/target/matchmaker-engine-1.0-SNAPSHOT-all.jar
 */
public final class EngineServer {

    private EngineServer() {}

    public static void main(String[] args) throws Exception {
        EngineSettings settings = EngineSettings.fromEnv(); //configurações das engines
        EventHub events = new EventHub();
        EngineNode node = new EngineNode(settings, MatchmakingConfig.DEFAULT, events);

        // addService registra os dois services na mesma porta: o MatchmakingService
        // (router -> engine) e o PeerService (engine <-> engine, replicação e heartbeat)
        Server server = ServerBuilder.forPort(settings.port())
                .addService(new MatchmakingServiceImpl(node, events))
                .addService(new PeerServiceImpl(node))
                .build()
                .start();
        node.start();

        System.out.printf("[%s] listening on port %d (primary of group %d, backup of group %d, replicating to %s)%n",
                settings.engineId(), settings.port(), settings.index(), settings.backedUpGroup(),
                settings.replicated() ? settings.backupAddress() : "nobody");

        // shutdown hook roda qnd o processo recebe SIGTERM, q é o que o Kubernetes
        // manda ao apagar um pod, assim a engine fecha o servidor e para as threads
        // direitinho (no teste de failover a gente mata o pod e a backup assume)
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.shutdown();
            node.close();
        }));

        // segura a thread main até o servidor terminar, sem isso o main acabava
        // e o processo saía logo dps de subir
        server.awaitTermination();
    }
}
