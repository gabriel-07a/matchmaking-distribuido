package br.edu.ifg.matchmaking.router.engine;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Associação engineId -> conexão gRPC. Vem da configuração ENGINES,
 * no formato: engine-0=host:porta,engine-1=host:porta
 * Nunca é inferida dos endereços.
 */
public class MapaEngines implements AutoCloseable {

    public static final String PADRAO =
            "engine-0=localhost:9090,engine-1=localhost:9091,engine-2=localhost:9092";

    private final Map<String, EngineGrpc> engines = new LinkedHashMap<>();

    public MapaEngines(String configuracao) {
        for (String par : configuracao.split(",")) {
            String[] partes = par.trim().split("=", 2);
            if (partes.length != 2 || partes[0].isBlank() || partes[1].isBlank()) {
                throw new IllegalArgumentException("entrada invalida em ENGINES: " + par);
            }
            engines.put(partes[0].trim(), new EngineGrpc(partes[1].trim()));
        }
    }

    public static MapaEngines doAmbiente() {
        return new MapaEngines(System.getenv().getOrDefault("ENGINES", PADRAO));
    }

    public EngineGrpc get(String engineId) {
        return engines.get(engineId);
    }

    public Map<String, EngineGrpc> todos() {
        return Map.copyOf(engines);
    }

    @Override
    public void close() throws InterruptedException {
        for (EngineGrpc engine : engines.values()) {
            engine.close();
        }
    }
}