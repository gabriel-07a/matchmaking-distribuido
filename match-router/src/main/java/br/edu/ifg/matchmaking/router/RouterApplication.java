package br.edu.ifg.matchmaking.router;

import io.javalin.Javalin;

public class RouterApplication {
    public static void main(String[] args) {
        String portaTexto = System.getenv("PORTA");
        int porta = portaTexto != null ? Integer.parseInt(portaTexto) : 8080;

        Javalin app = Javalin.create();

        app.ws("/ws/matchmaking", ws-> {
            ws.onConnect(ctx->System.out.println("conectou"));

            ws.onMessage(ctx->{
               String mensagem = ctx.message();
               System.out.println("recebeu: " + mensagem);
               ctx.send("eco: " + mensagem);

            });

            ws.onClose(ctx->System.out.println("desconectou"));

        });
        app.start(porta);


    }
}