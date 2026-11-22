package br.edu.ifg.matchmaking.router.ws;

import io.javalin.websocket.WsContext;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class Sessoes {

    private static final Map<String, WsContext> SESSOES = new ConcurrentHashMap<>();

    private Sessoes() {
    }

    public static void registrar(String playerId, WsContext ctx) {
        WsContext anterior = SESSOES.put(playerId, ctx);
        if (anterior != null && anterior != ctx) {
            anterior.closeSession();
        }
    }

    public static void remover(WsContext ctx) {
        SESSOES.values().removeIf(c -> c == ctx);
    }

    public static WsContext buscar(String playerId) {
        return SESSOES.get(playerId);
    }

    public static int quantidade() {
        return SESSOES.size();
    }
}
