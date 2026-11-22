package br.edu.ifg.matchmaking.router.ws;

public record Join(String playerId, int mmr, String region, long ts) {
}
