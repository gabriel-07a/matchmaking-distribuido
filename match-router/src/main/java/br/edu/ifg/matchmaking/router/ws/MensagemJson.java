package br.edu.ifg.matchmaking.router.ws;

import com.fasterxml.jackson.databind.ObjectMapper;

public final class MensagemJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private MensagemJson() {
    }

    public static Join lerJoin(String texto) throws Exception {
        Join join = MAPPER.readValue(texto, Join.class);

        if (join.type() == null || !join.type().equals("JOIN")) {
            throw new IllegalArgumentException("tipo de mensagem invalido, esperado JOIN");
        }
        if (join.playerId() == null || join.playerId().isBlank()) {
            throw new IllegalArgumentException("campo playerId ausente");
        }
        if (join.mmr() == null) {
            throw new IllegalArgumentException("campo mmr ausente");
        }
        if (join.region() == null || join.region().isBlank()) {
            throw new IllegalArgumentException("campo region ausente");
        }
        if (join.ts() == null) {
            throw new IllegalArgumentException("campo ts ausente");
        }
        return join;
    }

    public static String paraTexto(Object object) throws Exception {
        return MAPPER.writeValueAsString(object);
    }
}