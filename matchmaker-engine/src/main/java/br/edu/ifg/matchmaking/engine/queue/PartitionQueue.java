package br.edu.ifg.matchmaking.engine.queue;


import br.edu.ifg.matchmaking.engine.domain.Ticket;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;

/**
 * Fila de uma partição, ordenada por MMR (ADR-0004, ADR-0009).
 *
 * Regra de concorrência: só UMA thread escreve (a thread da partição,
 * "single writer"). Por isso as operações compostas (olhar e depois inserir)
 * não precisam de lock. As estruturas são concorrentes só para que outras
 * threads (o GetLoad, por exemplo) possam LER o tamanho com segurança.
 */

public final class PartitionQueue {

    private final int partitionId;
    //foi usado coleções concorrentes abaixo para que a leitura de várias threads sejam thread-safe sem travar essa partição
    //mantém os tickets ordenados pelo comparador BY_MMR
    private final NavigableSet<Ticket> byMmr = new ConcurrentSkipListSet<>(Ticket.BY_MMR);
    //índice de ticketId -> Ticket em o(1), podendo ser usado para achar e remover pelo ID e checar idempotencia
    private final Map<String, Ticket> byTicketId = new ConcurrentHashMap<>();
    //índice playerId -> ticketId tbm em o(1), pra garantir que cada jogador tem apenas um ticket
    private final Map<String, String> ticketIdByPlayer = new ConcurrentHashMap<>();
    //construtor básico da classe
    public PartitionQueue(int partitionId){
        if(partitionId < 0){
            throw new IllegalArgumentException("partitionId must be >= 0");
        }

        this.partitionId = partitionId;
    }
    //metodo da entrada na fila e regras de negocio
    public EnqueueOutcome enqueue(Ticket ticket){
        Objects.requireNonNull(ticket, "ticket");
        //checagem de idempotencia
        Ticket existing = byTicketId.get(ticket.ticketId());
        if(existing != null){
            if(!existing.playerId().equals(ticket.playerId())){
                //se o ticket que já existe é de outro jogador lança exception
                throw new IllegalArgumentException(
                        "ticketId " + ticket.ticketId() + " already belongs to another player"
                );
            }
            //se for o mesmo jogador lança duplicate
            return EnqueueOutcome.DUPLICATE;
        }
        //se ele já está na fila
        if(ticketIdByPlayer.containsKey(ticket.playerId())){
            return EnqueueOutcome.ALREADY_QUEUED;
        }

        byMmr.add(ticket);
        byTicketId.put(ticket.ticketId(), ticket);
        ticketIdByPlayer.put(ticket.playerId(), ticket.ticketId());
        return EnqueueOutcome.ACCEPTED;
    }

    public Optional<Ticket> remove(String ticketId){
        Ticket ticket = byTicketId.remove(ticketId);
        if(ticket == null){
            return Optional.empty();
        }
        byMmr.remove(ticket);
        ticketIdByPlayer.remove(ticket.playerId(), ticketId);
        return Optional.of(ticket);
    }

    public void removeAll(Collection<Ticket> tickets){
        for(Ticket ticket : tickets){
            remove(ticket.ticketId());
        }
    }

    public Optional<Ticket> find(String ticketId){
        return Optional.ofNullable(byTicketId.get(ticketId));
    }
    public boolean isQueued(String playerId){
        return ticketIdByPlayer.containsKey(playerId);
    }
    public int size(){
        return byTicketId.size();
    }

    public List<Ticket> snapshot(){
        return new ArrayList<>(byMmr);
    }

    public int partitionId(){
        return partitionId;
    }
}
