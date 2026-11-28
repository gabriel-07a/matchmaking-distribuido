package br.edu.ifg.matchmaking.router.ws;

public record Join(String type, String playerId, Integer mmr, String region, Long ts) {
}