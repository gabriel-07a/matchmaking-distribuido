package br.edu.ifg.matchmaking.router.balancing;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;

class BoundedLoadBucketsTest {

    @Test
    void cargaUniformeNaoDivideNemJunta() {
        Map<String, Double> cargas = Map.of("engine-0", 10.0, "engine-1", 10.0, "engine-2", 10.0);
        double media = BoundedLoadBuckets.media(cargas);
        assertFalse(BoundedLoadBuckets.deveDividir(10.0, media));
        assertFalse(BoundedLoadBuckets.deveJuntar(10.0, media));
    }

    @Test
    void cargaConcentradaDivide() {
        // média 10; 13 > 1,25 × 10
        assertTrue(BoundedLoadBuckets.deveDividir(13.0, 10.0));
    }

    @Test
    void cargaBaixaJunta() {
        // 7 < 0,8 × 10
        assertTrue(BoundedLoadBuckets.deveJuntar(7.0, 10.0));
    }

    @Test
    void histereseNaoMudaNaFaixaIntermediaria() {
        // entre 0,8× e 1,25× não divide nem junta
        assertFalse(BoundedLoadBuckets.deveDividir(12.0, 10.0));
        assertFalse(BoundedLoadBuckets.deveJuntar(12.0, 10.0));
        assertFalse(BoundedLoadBuckets.deveDividir(8.5, 10.0));
        assertFalse(BoundedLoadBuckets.deveJuntar(8.5, 10.0));
    }

    @Test
    void empateEscolheSempreOMesmoEngine() {
        Map<String, Double> cargas = Map.of("engine-2", 5.0, "engine-1", 5.0, "engine-0", 9.0);
        assertEquals("engine-1", BoundedLoadBuckets.menosCarregado(cargas));
    }
}