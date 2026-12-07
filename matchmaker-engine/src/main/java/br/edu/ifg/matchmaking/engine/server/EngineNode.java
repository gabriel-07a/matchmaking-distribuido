package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.contracts.v1.LoadReport;
import br.edu.ifg.matchmaking.contracts.v1.PartitionStatus;
import br.edu.ifg.matchmaking.contracts.v1.Role;
import br.edu.ifg.matchmaking.engine.domain.MatchmakingConfig;
import br.edu.ifg.matchmaking.engine.domain.Ticket;
import br.edu.ifg.matchmaking.engine.matching.ProposedMatch;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * o estado de uma engine: os grupos de replicação que ela atende
 *
 * cada engine tem dois grupos:
 *   ownGroup: o PRÓPRIO grupo, do qual ela é primária (engine-N -> grupo N)
 *   backup: a cópia do grupo da engine anterior no anel, q ela assume se aquela cair
 * com 1 engine só não tem backup e o ownGroup já começa como primário
 *
 * é aqui que tbm a sala formada vira evento para os routers e que se monta
 * a resposta do GetLoad.
 */
public final class EngineNode implements AutoCloseable {

    private final EngineSettings settings;
    private final EventHub events;

    // Grupo de que esta engine é primária, Começa com época 1
    private final ReplicaGroup ownGroup;

    // cópia do grupo da engine anterior, null sem replicação
    private final BackupReplica backup;

    // manda as alterações do ownGroup pra próxima engine, null sem replicação
    private final PrimaryReplicator replicator;

    public EngineNode(EngineSettings settings, MatchmakingConfig config, EventHub events) {
        this.settings = settings;
        this.events = events;
        // com replicação o ownGroup começa NÃO primário: só vira primário dps de confirmar
        // com a backup q ninguém assumiu o lugar dele (ver PrimaryReplicator)
        // this::onMatch: a cada sala formada no grupo esse nó é avisado
        this.ownGroup = new ReplicaGroup(settings.index(), !settings.replicated(), 1, config, this::onMatch);
        if (settings.replicated()) {
            this.backup = new BackupReplica(settings, config, this::onMatch);
            this.replicator = new PrimaryReplicator(settings, ownGroup);
            ownGroup.setReplicator(replicator);
        } else {
            this.backup = null;
            this.replicator = null;
        }
    }

    // liga a varredura, o heartbeat e o detector de falha (chamado dps que o servidor gRPC subiu)
    public void start() {
        ownGroup.startMatching(settings.scanInterval());
        if (backup != null) {
            backup.start();
            replicator.start();
        }
    }

    /**
     * em qual grupo entra um ticket dessa partição
     *
     * se a partição é a de casa do grupo q essa engine guarda como backup E esse grupo
     * já foi promovido aqui (a engine anterior caiu), o ticket vai pra ele, é o failover
     * do ponto de vista do router: ele manda pra cá e a fila continua de onde parou
     *
     * qlqr outra partição vai pro próprio grupo, se não for a "de casa" o ticket
     * veio por transbordo do balanceador e vai para uma fila lógica separada dentro
     * do grupo (ver ReplicaGroup), a engine aceita QUALQUER partição: é
     * isso que permite ao router desviar jogadores de uma faixa cheia para outra engine
     */
    public ReplicaGroup groupFor(int partitionId) {
        if (backup != null && partitionId == backup.group().groupId() && backup.group().isPrimary()) {
            return backup.group();
        }
        return ownGroup;
    }

    // os grupos dessa engine, o próprio e a cópia
    private List<ReplicaGroup> groups() {
        List<ReplicaGroup> groups = new ArrayList<>();
        groups.add(ownGroup);
        if (backup != null) {
            groups.add(backup.group());
        }
        return groups;
    }

    /**
     * chamado pela thread do grupo qnd uma sala é formada
     * escreve no log (aparece no "kubectl logs" durante a demo) e publica o
     * evento MatchFound para todos os routers inscritos
     */
    private void onMatch(ReplicaGroup group, int partitionId, ProposedMatch match) {
        System.out.printf("[%s] match formed: group=%d epoch=%d partition=%d spread=%d players=%s%n",
                settings.engineId(), group.groupId(), group.epoch(), partitionId, match.mmrSpread(),
                match.tickets().stream().map(Ticket::playerId).toList());
        events.publish(ProtoMapper.matchFound(partitionId, group.epoch(), match, Instant.now()));
    }

    /**
     * resposta do GetLoad, que o router chama a cada 500 ms
     *
     * load_score = total de tickets esperando nos grupos em q essa engine é primária,
     * é uma carga MEDIDA, não um número fixo no yaml: quanto mais jogadores esperando,
     * mais cheia a engine, a cópia de backup não conta pq ela não pareia ninguém
     * o BoundedLoadBuckets do router compara esse valor com a média das engines
     *
     * a lista de partições informa, para cada fila, o papel (primária/backup), a
     * época e o tamanho. É assim que o router descobre quem manda em cada partição
     * (dps de um failover a partição 0 aparece como PRIMARY na engine-1)
     */
    public LoadReport loadReport() {
        LoadReport.Builder report = LoadReport.newBuilder()
                .setEngineId(settings.engineId())
                .setReportedAt(ProtoMapper.timestamp(Instant.now()));
        int load = 0;
        for (ReplicaGroup group : groups()) {
            if (group.isPrimary()) {
                load += group.queuedTickets();
            }
            Map<Integer, Integer> partitions = group.queuedByPartition();
            // a partição de casa sempre aparece, mesmo com a fila vazia, pro router saber o papel
            partitions.putIfAbsent(group.groupId(), 0);
            for (Map.Entry<Integer, Integer> entry : partitions.entrySet()) {
                report.addPartitions(PartitionStatus.newBuilder()
                        .setPartitionId(entry.getKey())
                        .setRole(roleOf(group, entry.getKey()))
                        .setEpoch(group.epoch())
                        .setQueuedTickets(entry.getValue()));
            }
        }
        return report.setLoadScore(load).build();
    }

    /**
     * papel dessa engine na partição, só a partição de casa do grupo tem papel de verdade
     * (PRIMARY ou BACKUP), as filas de transbordo vão como UNSPECIFIED, senão o router
     * achava q essa engine virou primária da faixa de outra engine
     */
    private static Role roleOf(ReplicaGroup group, int partitionId) {
        if (partitionId != group.groupId()) {
            return Role.ROLE_UNSPECIFIED;
        }
        return group.isPrimary() ? Role.ROLE_PRIMARY : Role.ROLE_BACKUP;
    }

    public EngineSettings settings() {
        return settings;
    }

    // usado pelo PeerServiceImpl, null sem replicação
    BackupReplica backup() {
        return backup;
    }

    // para as threads dos grupos e a conexão com a backup (desligamento da engine)
    @Override
    public void close() {
        if (replicator != null) {
            replicator.close();
            backup.close();
        }
        ownGroup.close();
    }
}
