package br.edu.ifg.matchmaking.router.ws;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MensagemJsonTest {

    @Test
    void leJoinValido() throws Exception {
        String texto = "{\"type\":\"JOIN\",\"playerId\":\"jogador1\",\"mmr\":1500,\"region\":\"BR\",\"ts\":1700000000000}";

        Join join = MensagemJson.lerJoin(texto);

        assertEquals("JOIN", join.type());
        assertEquals("jogador1", join.playerId());
        assertEquals(1500, join.mmr());
        assertEquals("BR", join.region());
        assertEquals(1700000000000L, join.ts());
    }

    @Test
    void recusaJoinSemTs() {
        String texto = "{\"type\":\"JOIN\",\"playerId\":\"jogador1\",\"mmr\":1500,\"region\":\"BR\"}";

        IllegalArgumentException erro = assertThrows(
                IllegalArgumentException.class,
                () -> MensagemJson.lerJoin(texto));

        assertEquals("campo ts ausente", erro.getMessage());
    }

    @Test
    void recusaTipoDiferenteDeJoin() {
        String texto = "{\"type\":\"ACCEPT\",\"playerId\":\"jogador1\",\"mmr\":1500,\"region\":\"BR\",\"ts\":1700000000000}";

        IllegalArgumentException erro = assertThrows(
                IllegalArgumentException.class,
                () -> MensagemJson.lerJoin(texto));

        assertEquals("tipo de mensagem invalido, esperado JOIN", erro.getMessage());
    }

    @Test
    void recusaJsonComSintaxeQuebrada() {
        String texto = "{\"playerId\":\"jogador1\",";

        assertThrows(Exception.class, () -> MensagemJson.lerJoin(texto));
    }
}