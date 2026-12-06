# Entrega minima - matchmaking distribuido

## O que funciona
- Router WebSocket (Javalin): JOIN recebe QUEUED ou ERRO.
- Router se comunica com os engines por gRPC.
- Balanceamento: RegistroCargas coleta a carga de cada engine por GetLoad, BoundedLoadBuckets aplica a regra de 1,25x a media, e escolherEngine desvia novos jogadores de faixas cheias para o engine menos carregado.
- Kubernetes (Docker Desktop): 2 replicas do router, 3 engines (engine-0, engine-1, engine-2) com Service proprio cada um, Ingress nginx.
- Teste de carga com k6: 200 JOINs, 200 QUEUED, 0 erros.
- Reposicao: kubectl delete pod em um engine; o Kubernetes recria o pod em cerca de 10 segundos (scripts/derrubar-engine.ps1).

## Limitacoes conhecidas
1. Carga simulada: ENGINE_CARGA fixo em 10, 80 e 10. Nao e carga medida.
2. Cargas antigas nao expiram: quando um engine cai, o router mantem o ultimo valor dele.
3. Sem fallback em UNAVAILABLE: um JOIN enviado a um engine caido falha em vez de ir para outro.
4. Engine falso: aceita qualquer particao, nao forma sala real e nao tem replicacao.
5. Engine real (matchmaker-engine do Gabriel, via engine-adapter) foi validado com um JOIN, mas nao esta integrado ao cluster.
6. Fora do escopo desta entrega: Ready Check com RabbitMQ, Postgres e replicacao primario-backup.
7. Empate de carga vai para o menor id (engine-0 antes de engine-2).

## Como reproduzir
1. Docker Desktop com Kubernetes ligado; kubectl get nodes deve mostrar o no Ready.
2. kubectl apply -f deploy/k8s/engines-cluster.yaml
3. kubectl apply -f deploy/k8s/router-deployment.yaml
4. kubectl port-forward -n ingress-nginx svc/ingress-nginx-controller 8095:80
5. k6 run load-tests/join.js
6. powershell -ExecutionPolicy Bypass -File scripts\derrubar-engine.ps1
