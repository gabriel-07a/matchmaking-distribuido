package br.edu.ifg.matchmaking.router.engine;

import br.edu.ifg.matchmaking.contracts.v1.GetLoadRequest;
import br.edu.ifg.matchmaking.contracts.v1.LoadReport;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingServiceGrpc;
import br.edu.ifg.matchmaking.contracts.v1.PartitionStatus;
import br.edu.ifg.matchmaking.contracts.v1.Role;
import br.edu.ifg.matchmaking.router.balancing.RegistroCargas;
import io.grpc.ManagedChannel;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class PollerCarga implements AutoCloseable {

    private final MatchmakingServiceGrpc.MatchmakingServiceBlockingStub stub;
    private final RegistroCargas registro;
    private final ScheduledExecutorService agendador = Executors.newSingleThreadScheduledExecutor();

    public PollerCarga(ManagedChannel canal, RegistroCargas registro) {
        this.stub = MatchmakingServiceGrpc.newBlockingStub(canal);
        this.registro = registro;
    }

    public void iniciar() {
        agendador.scheduleAtFixedRate(this::consultar, 0, 500, TimeUnit.MILLISECONDS);
    }

    private void consultar() {
        try {
            LoadReport relatorio = stub.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getLoad(GetLoadRequest.newBuilder().build());
            registro.atualizar(relatorio.getEngineId(), relatorio.getLoadScore());
            for (PartitionStatus p : relatorio.getPartitionsList()) {
                if (p.getRole() == Role.ROLE_PRIMARY) {
                    registro.registrarPrimario(p.getPartitionId(), relatorio.getEngineId(), p.getEpoch());
                }
            }
        } catch (Exception e) {
            System.out.println("falha ao consultar carga: " + e.getMessage());
        }
    }

    @Override
    public void close() {
        agendador.shutdownNow();
    }
}