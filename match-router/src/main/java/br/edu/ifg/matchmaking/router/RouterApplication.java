package br.edu.ifg.matchmaking.router;

import br.edu.ifg.matchmaking.contracts.v1.MatchmakingEvent;
import br.edu.ifg.matchmaking.router.balancing.BoundedLoadBuckets;
import br.edu.ifg.matchmaking.router.balancing.RegistroCargas;
import br.edu.ifg.matchmaking.router.balancing.Tier;
import br.edu.ifg.matchmaking.router.engine.*;
import br.edu.ifg.matchmaking.router.ws.Erro;
import br.edu.ifg.matchmaking.router.ws.Join;
import br.edu.ifg.matchmaking.router.ws.MensagemJson;
import br.edu.ifg.matchmaking.router.ws.Queued;
import br.edu.ifg.matchmaking.router.ws.Sessoes;
import br.edu.ifg.matchmaking.router.ws.TicketIds;
import io.javalin.Javalin;

import io.grpc.StatusRuntimeException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class RouterApplication {
    public static void main(String[] args) throws Exception {
        MapaEngines mapa = MapaEngines.doAmbiente();
        System.out.println("engines configurados: " + mapa.todos().keySet());

        String portaTexto = System.getenv("PORTA");
        int porta = portaTexto != null ? Integer.parseInt(portaTexto) : 8080;

        // um cliente gRPC por engine, criado pelo MapaEngines a partir de ENGINES
        Map<String, EngineGrpc> engines = mapa.todos();
        // assina os eventos de TODAS as engines logo na subida: uma sala pode sair de
        // qualquer uma (faixa própria, transbordo ou grupo assumido num failover)
        List<ClienteEventos> assinaturas = new ArrayList<>();
        for (EngineGrpc engine : engines.values()) {
            ClienteEventos eventos = new ClienteEventos(engine.canal());
            eventos.assinarSeNecessario("router-1", RouterApplication::tratarEvento);
            assinaturas.add(eventos);
        }

        String[] enderecosCarga = System.getenv()
                .getOrDefault("ENGINE_POLL", "localhost:9090,localhost:9091,localhost:9092")
                .split(",");

        RegistroCargas registro = new RegistroCargas();
        List<EngineGrpc> conexoesCarga = new ArrayList<>();
        List<PollerCarga> pollers = new ArrayList<>();
        for (String endereco : enderecosCarga) {
            EngineGrpc conexao = new EngineGrpc(endereco.trim());
            conexoesCarga.add(conexao);
            PollerCarga poller = new PollerCarga(conexao.canal(), registro);
            poller.iniciar();
            pollers.add(poller);
        }

        ScheduledExecutorService analise = Executors.newSingleThreadScheduledExecutor();
        analise.scheduleAtFixedRate(registro::imprimirAnalise, 2, 2, TimeUnit.SECONDS);

        Javalin app = Javalin.create();

        app.ws("/ws/matchmaking", ws -> {
            ws.onConnect(ctx -> System.out.println("conectou"));

            ws.onMessage(ctx -> {
                String mensagem = ctx.message();
                System.out.println("recebeu: " + mensagem);
                try {
                    Join join = MensagemJson.lerJoin(mensagem);

                    Tier tier = Tier.doMmr(join.mmr());

                    String ja = ctx.attribute("playerId");
                    if (ja != null && !ja.equals(join.playerId())) {
                        ctx.send(MensagemJson.paraTexto(new Erro("ERRO", "conexao ja usa outro playerId")));
                        return;
                    }

                    String ticketId = TicketIds.novo();

                    EngineClient.ResultadoEnqueue resultado =
                            enfileirar(tier, ticketId, join, engines, registro);

                    switch (resultado) {
                        case ACCEPTED, DUPLICATE -> {
                            ctx.attribute("playerId", join.playerId());
                            ctx.attribute("ticketId", ticketId);
                            Sessoes.registrar(join.playerId(), ctx);
                            ctx.send(MensagemJson.paraTexto(new Queued("QUEUED", join.playerId(), tier.name())));

                        }
                        case NOT_PRIMARY -> ctx.send(MensagemJson.paraTexto(
                                new Erro("ERRO", "engine nao primario para a particao")));
                        case ALREADY_QUEUED -> ctx.send(MensagemJson.paraTexto(
                                new Erro("ERRO", "jogador ja esta na fila")));
                        case IN_MATCH -> ctx.send(MensagemJson.paraTexto(
                                new Erro("ERRO", "jogador ja esta em partida")));
                        case PENALIZED -> ctx.send(MensagemJson.paraTexto(
                                new Erro("ERRO", "jogador penalizado")));
                    }
                } catch (Exception e) {
                    Erro erro = new Erro("ERRO", e.getMessage());
                    try {
                        ctx.send(MensagemJson.paraTexto(erro));
                    } catch (Exception ignorado) {
                        System.out.println("falha ao responder: " + ignorado.getMessage());
                    }
                }
            });

            ws.onClose(ctx -> {
                Sessoes.remover(ctx);
                System.out.println("desconectou");
            });
        });

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            analise.shutdownNow();
            pollers.forEach(PollerCarga::close);
            for (EngineGrpc conexao : conexoesCarga) {
                try {
                    conexao.close();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            try {
                mapa.close();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));

        app.start(porta);
    }

    /**
     * Envia o JOIN para o engine escolhido pelo balanceamento. A partição
     * continua sendo a da faixa (tier.ordinal()). Se o destino transbordado
     * responder NOT_PRIMARY, tenta de novo no engine original.
     */
    static EngineClient.ResultadoEnqueue enfileirar(Tier tier, String ticketId, Join join,
                                                    Map<String, EngineGrpc> engines,
                                                    RegistroCargas registro) {
        int particao = tier.ordinal();
        String original = registro.primarioDe(particao, tier.enginePrimario());
        String destino = BoundedLoadBuckets.escolherEngine(original, registro.copia());

        if (!destino.equals(original)) {
            System.out.println("transbordo faixa=" + tier.name() + " de " + original + " para " + destino);
        }

        // ordem de tentativa: destino escolhido, primário da faixa, depois as outras engines
        Set<String> ordem = new LinkedHashSet<>();
        ordem.add(destino);
        ordem.add(original);
        ordem.addAll(engines.keySet());

        for (String candidato : ordem) {
            EngineGrpc engine = engines.get(candidato);
            if (engine == null) {
                continue;
            }
            try {
                EngineClient.ResultadoEnqueue resultado =
                        engine.enqueue(particao, ticketId, join.playerId(), join.mmr());
                if (resultado == EngineClient.ResultadoEnqueue.NOT_PRIMARY) {
                    System.out.println("engine " + candidato + " respondeu NOT_PRIMARY; tentando outro");
                    continue;
                }
                return resultado;
            } catch (StatusRuntimeException e) {
                System.out.println("falha em " + candidato + " (" + e.getStatus().getCode() + "); tentando outro");
            }
        }
        throw new IllegalStateException("nenhum engine disponivel para a faixa " + tier.name());
    }

    static void tratarEvento(MatchmakingEvent evento) {
        if (!evento.hasMatchFound()) {
            return;
        }
        System.out.println("evento recebido: match " + evento.getMatchFound().getMatchId());
        evento.getMatchFound().getPlayersList().forEach(jogador -> {
            var ctx = Sessoes.buscar(jogador.getPlayerId());
            if (ctx != null) {
                ctx.send("{\"type\":\"READY_CHECK\",\"matchId\":\"" + evento.getMatchFound().getMatchId() + "\",\"deadlineMs\":15000}");
            }
        });
    }
}
