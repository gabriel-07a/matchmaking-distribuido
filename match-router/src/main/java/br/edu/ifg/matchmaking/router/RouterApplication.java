package br.edu.ifg.matchmaking.router;

import br.edu.ifg.matchmaking.router.ws.Erro;
import br.edu.ifg.matchmaking.router.ws.Join;
import br.edu.ifg.matchmaking.router.ws.MensagemJson;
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
                    System.out.println("JOIN lido: " + join);
                    ctx.send("JOIN recebido");
                } catch (Exception e) {
                    Erro erro = new Erro("ERRO", e.getMessage());
                    ctx.send(MensagemJson.paraTexto(erro));
                }
            });

            ws.onClose(ctx -> System.out.println("desconectou"));
        });

        app.start(porta);
    }
}