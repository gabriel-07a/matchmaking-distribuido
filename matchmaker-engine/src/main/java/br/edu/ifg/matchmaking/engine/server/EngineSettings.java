package br.edu.ifg.matchmaking.engine.server;

import java.time.Duration;
import java.util.Map;

/**
 * Configuração de uma engine, lida das variáveis de ambiente.
 *
 * No Kubernetes, essas variáveis vêm do yaml de cada engine, o campo "env"
 * assim a mesma imagem roda como engine-0, engine-1 ou engine-2
 * só muda o ENGINE_ID que cada pod recebe
 *
 * Variáveis lidas (todas têm valor padrão, para rodar local sem configurar nada):
 * <ul>
 *   <li>ENGINE_ID             - nome da engine, no formato engine-N (padrão engine-0)</li>
 *   <li>ENGINE_PORTA          - porta do gRPC (padrão 9090). É o nome que o yaml do
 *                               router já usa; ENGINE_PORT também é aceito.</li>
 *   <li>CLUSTER_SIZE          - quantas engines existem no anel (padrão 3), com 1 não tem replicação</li>
 *   <li>SCAN_INTERVAL_MS      - intervalo da varredura de pareamento (padrão 500 ms)</li>
 *   <li>BACKUP_ADDRESS        - host:porta da próxima engine do anel, q guarda a cópia do
 *                               meu grupo, se não vier é montado com o PEER_ADDRESS_TEMPLATE</li>
 *   <li>PEER_ADDRESS_TEMPLATE - modelo do endereço das engines, o %d vira o número
 *                               (padrão matchmaker-engine-%d:9090, q é o nome do Service no k8s)</li>
 *   <li>HEARTBEAT_INTERVAL_MS - de qnt em qnt tempo a primária manda "tô viva" (padrão 500 ms)</li>
 *   <li>FAILOVER_TIMEOUT_MS   - qnt tempo sem heartbeat até a backup assumir (padrão 2000 ms)</li>
 * </ul>
 *
 * É um record: imutável, depois de lida a configuração não muda.
 *
 * @param engineId          ex.: "engine-1"
 * @param index             número da engine (o "1" de engine-1). É também o número do
 *                          grupo de replicação de que ela é primária e da sua partição
 *                          "de casa" (engine-0 -> partição 0 = PRATA, e assim por diante)
 * @param port              porta do servidor gRPC
 * @param clusterSize       quantas engines existem (usado no anel primário/backup)
 * @param scanInterval      de quanto em quanto tempo o MatchFinder roda
 * @param backupAddress     pra onde essa engine replica o grupo dela
 * @param heartbeatInterval intervalo do heartbeat
 * @param failoverTimeout   silêncio máximo antes da backup assumir
 */
public record EngineSettings(String engineId, int index, int port, int clusterSize, Duration scanInterval,
                             String backupAddress, Duration heartbeatInterval, Duration failoverTimeout) {

    // Lê a configuração das variáveis de ambiente do processo no yaml
    public static EngineSettings fromEnv() {
        return from(System.getenv());
    }

    /**
     * esse metodo que recebe o mapa de variáveis como parâmetro
     * Separada do fromEnv() para poder ser testada sem mexer no ambiente real(apenas passando um Map)
     */
    static EngineSettings from(Map<String, String> env) {
        String engineId = env.getOrDefault("ENGINE_ID", "engine-0");
        int index = indexOf(engineId);

        // Aceita os dois nomes: ENGINE_PORTA e ENGINE_PORT.
        int port = Integer.parseInt(env.getOrDefault("ENGINE_PORTA", env.getOrDefault("ENGINE_PORT", "9090")));
        //quantidade de engines
        int clusterSize = Integer.parseInt(env.getOrDefault("CLUSTER_SIZE", "3"));
        //esse scanMs é o tempo que vai levar para um pareamente acontecer e outro
        long scanMs = Long.parseLong(env.getOrDefault("SCAN_INTERVAL_MS", "500"));

        // a backup é a próxima do anel, a última volta pra engine-0 (por isso o %)
        String template = env.getOrDefault("PEER_ADDRESS_TEMPLATE", "matchmaker-engine-%d:9090");
        String backupAddress = env.getOrDefault("BACKUP_ADDRESS",
                String.format(template, (index + 1) % clusterSize));

        long heartbeatMs = Long.parseLong(env.getOrDefault("HEARTBEAT_INTERVAL_MS", "500"));
        long failoverMs = Long.parseLong(env.getOrDefault("FAILOVER_TIMEOUT_MS", "2000"));

        return new EngineSettings(engineId, index, port, clusterSize, Duration.ofMillis(scanMs),
                backupAddress, Duration.ofMillis(heartbeatMs), Duration.ofMillis(failoverMs));
    }

    // com uma engine só não tem pra quem replicar
    public boolean replicated() {
        return clusterSize > 1;
    }

    // número do grupo q essa engine guarda como backup, é o da engine anterior no anel
    public int backedUpGroup() {
        return (index - 1 + clusterSize) % clusterSize;
    }

    // nome da engine dona de um grupo, só pra log ("engine-0")
    public static String engineName(int group) {
        return "engine-" + group;
    }

    /**
     * Extrai o número do nome da engine: "engine-2" -> 2
     * e pega o que vem depois do ÚLTIMO hífen, então "matchmaker-engine-2" também funciona
     * (é o nome que um pod de StatefulSet recebe no Kubernetes)
     */
    static int indexOf(String engineId) {
        int dash = engineId.lastIndexOf('-');
        if (dash < 0) {
            throw new IllegalArgumentException("ENGINE_ID must look like engine-<n>: " + engineId);
        }
        return Integer.parseInt(engineId.substring(dash + 1));
    }
}
