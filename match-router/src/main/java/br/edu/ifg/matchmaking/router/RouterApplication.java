package br.edu.ifg.matchmaking.router;

import br.edu.ifg.matchmaking.router.balancing.Tier;
import br.edu.ifg.matchmaking.router.ws.Erro;
import br.edu.ifg.matchmaking.router.ws.Join;
import br.edu.ifg.matchmaking.router.ws.MensagemJson;
import br.edu.ifg.matchmaking.router.ws.Queued;
import br.edu.ifg.matchmaking.router.ws.Sessoes;
import io.javalin.Javalin;

public class RouterApplication {
    public static void main(String[] args) {
        String portaTexto = System.getenv("PORTA");
        int porta = portaTexto != null ? Integer.parseInt(portaTexto) : 8080;

        Javalin app = Javalin.create();

        app.ws("/ws/matchmaking", ws -> {
            ws.onConnect(ctx -> System.out.println("conectou"));

            ws.onMessage(ctx -> {
                String mensagem = ctx.message();
                System.out.println("recebeu: " + mensagem);
                try {
                    Join join = MensagemJson.lerJoin(mensagem);

                    // Calcula o tier antes de registrar a sessão.
                    // MMR fora de 0..MAX lança IllegalArgumentException aqui,
                    // que cai no catch e vira ERRO, sem deixar sessão registrada.
                    Tier tier = Tier.doMmr(join.mmr());

                    //serve para evitar sessoes fantasmas
                    String ja = ctx.attribute("playerId");
                    if (ja != null && !ja.equals(join.playerId())) {
                        ctx.send(MensagemJson.paraTexto(new Erro("ERRO", "conexao ja usa outro playerId")));
                        return;
                    }
                    ctx.attribute("playerId", join.playerId());

                    Sessoes.registrar(join.playerId(), ctx);
                    Queued queued = new Queued("QUEUED", join.playerId(), tier.name());
                    ctx.send(MensagemJson.paraTexto(queued));
                } catch (Exception e) {
                    Erro erro = new Erro("ERRO", e.getMessage());
                    ctx.send(MensagemJson.paraTexto(erro));
                }
            });

            ws.onClose(ctx -> {
                Sessoes.remover(ctx);
                System.out.println("desconectou");
            });
        });

        app.start(porta);
    }
}