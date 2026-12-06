package br.edu.ifg.matchmaking.router.balancing;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EscolherEngineTest {

    @Test
    void mantemOriginalQuandoNaoEstaCheio() {
        Map<String, Double> cargas = Map.of("engine-0", 50.0, "engine-1", 50.0, "engine-2", 50.0);
        assertEquals("engine-0", BoundedLoadBuckets.escolherEngine("engine-0", cargas));
    }

    @Test
    void transbordaParaOMenosCarregadoNaoCheio() {
        Map<String, Double> cargas = Map.of("engine-0", 100.0, "engine-1", 30.0, "engine-2", 5.0);
        assertEquals("engine-2", BoundedLoadBuckets.escolherEngine("engine-0", cargas));
    }

    @Test
    void empateDeCargaEhResolvidoPeloId() {
        Map<String, Double> cargas = Map.of("engine-0", 100.0, "engine-2", 10.0, "engine-1", 10.0);
        assertEquals("engine-1", BoundedLoadBuckets.escolherEngine("engine-0", cargas));
    }

    @Test
    void engineUnicoFicaComOriginal() {
        Map<String, Double> cargas = Map.of("engine-0", 100.0);
        assertEquals("engine-0", BoundedLoadBuckets.escolherEngine("engine-0", cargas));
    }

    @Test
    void originalAusenteDoMapaDevolveOriginal() {
        Map<String, Double> cargas = Map.of("engine-1", 10.0, "engine-2", 10.0);
        assertEquals("engine-0", BoundedLoadBuckets.escolherEngine("engine-0", cargas));
    }
}