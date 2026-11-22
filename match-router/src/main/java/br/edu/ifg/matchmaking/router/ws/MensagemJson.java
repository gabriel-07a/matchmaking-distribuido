package br.edu.ifg.matchmaking.router.ws;

import com.fasterxml.jackson.databind.ObjectMapper;

public final class MensagemJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private MensagemJson() {
    }

    public static Join lerJoin(String texto) throws Exception {
        return MAPPER.readValue(texto, Join.class);
    }
}