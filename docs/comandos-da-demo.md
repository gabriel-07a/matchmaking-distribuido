# comandos da demo (rodando na minha máquina)

passo a passo de tudo q eu rodo pra subir o sistema no kubernetes e fazer os testes na frente do professor.
todos os comandos são rodados da raiz do projeto e na branch `main`

```bash
cd ~/code/intellij-ide/matchmaking-distribuido
```

```bash
git switch main
```

o kubectl, o k3d e o k6 tão instalados em `~/.local/bin`, se algum deles der "command not found" é pq essa pasta não tá no PATH:

```bash
export PATH="$HOME/.local/bin:$PATH"
```

---

## 1. subir o cluster

### 1.1 apagar o cluster antigo (se tiver)

```bash
k3d cluster delete matchmaking
```

apaga o cluster inteiro, com os pods e tudo, pra começar do zero. se não tiver cluster ele só avisa e segue

### 1.2 criar o cluster

```bash
k3d cluster create matchmaking --agents 2 --k3s-arg "--disable=traefik@server:0" --wait
```

o k3d roda o k3s (um kubernetes leve) dentro de containers docker. `--agents 2` cria 3 nós no total (1 server + 2 agents), pra mostrar os pods espalhados em máquinas diferentes. o traefik é desligado pq a gente não usa, e o `--wait` espera o cluster ficar pronto

pra conferir os nós:

```bash
kubectl get nodes
```

### 1.3 gerar as imagens

só precisa se eu mudei código, se não as imagens já tão no docker

```bash
docker build -f matchmaker-engine/Dockerfile -t matchmaking-engine:v1 .
```

```bash
docker build -f match-router/Dockerfile -t matchmaking-router:latest .
```

o primeiro gera a imagem da engine e o segundo a do router. os dois compilam com o maven dentro do docker, então não precisa rodar o `mvn` antes

### 1.4 colocar as imagens dentro do cluster

```bash
k3d image import matchmaking-engine:v1 matchmaking-router:latest -c matchmaking
```

os nós do k3d não enxergam as imagens do meu docker, então tem q importar. sem isso os pods ficam em `ErrImagePull`

### 1.5 subir os pods

```bash
kubectl apply -k deploy/k8s
```

aplica todos os yaml do `deploy/k8s` (o `kustomization.yaml` lista quais). cria as 3 engines, cada uma com o seu Service, e o router com 2 réplicas

```bash
kubectl get pods -o wide -w
```

acompanha os pods subindo. espera os 5 ficarem `Running` e `1/1` (o `1/1` só aparece dps q a readiness probe passa). a coluna NODE mostra em qual nó cada um caiu. sai com Ctrl+C

### 1.6 expor o router

```bash
kubectl port-forward svc/match-router 8080:8080
```

abre a porta 8080 da minha máquina direto pro Service do router. **deixa esse terminal aberto**, os testes do k6 conectam em `ws://localhost:8080/ws/matchmaking`

---

## 2. terminais de log

abro um terminal pra cada engine e um pro router, assim dá pra mostrar ao vivo o q acontece

```bash
kubectl logs -f deploy/matchmaker-engine-0
```

```bash
kubectl logs -f deploy/matchmaker-engine-1
```

```bash
kubectl logs -f deploy/matchmaker-engine-2
```

o `-f` fica acompanhando o log. logo q sobe cada engine tem q mostrar `confirmed` ou `resynced`, isso quer dizer q ela já tá replicando pra backup dela

```bash
kubectl logs -f -l app=match-router --prefix
```

mostra o log das 2 réplicas do router juntas, o `--prefix` coloca o nome do pod na frente de cada linha

---

## 3. teste de pareamento

```bash
k6 run -e MMR=500 -e PREFIX=prata load-tests/sala.js
```

```bash
k6 run -e MMR=1400 -e PREFIX=ouro load-tests/sala.js
```

```bash
k6 run -e MMR=2100 -e PREFIX=diamante load-tests/sala.js
```

cada comando conecta 5 jogadores de uma faixa (PRATA cai na engine-0, OURO na engine-1, DIAMANTE na engine-2) e espera eles receberem o `READY_CHECK`

o q mostrar:
- no k6: `queued: 5` e `ready_check: 5`
- na engine da faixa: `match formed: group=N epoch=1 ... players=[prata1, ..., prata5]`

---

## 4. teste de balanceamento de carga

```bash
k6 run load-tests/carga.js
```

manda 40 jogadores de OURO por segundo durante 20 s, tudo na mesma faixa, pra lotar a engine-1

o q mostrar:
- no router: `engine-1 score=... CHEIO` e dps `transbordo faixa=OURO de engine-1 para engine-0` (ou engine-2)
- no k6: `jogadores_queued: 801` e nenhum erro
- salas sendo formadas nas 3 engines, não só na engine-1

pra contar quantas salas cada engine formou:

```bash
for i in 0 1 2; do echo "engine-$i: $(kubectl logs deploy/matchmaker-engine-$i | grep -c 'match formed') salas"; done
```

pra ver pra onde o router desviou:

```bash
kubectl logs -l app=match-router --tail=-1 | grep transbordo | awk '{print $NF}' | sort | uniq -c
```

---

## 5. reiniciar antes do failover

o teste de carga deixa jogador sobrando nas filas, então antes do failover eu reinicio tudo. **um comando de cada vez**

```bash
kubectl scale deployment matchmaker-engine-0 matchmaker-engine-1 matchmaker-engine-2 --replicas=0
```

desliga as 3 engines. antes do próximo passo espera os pods delas sumirem do `kubectl get pods`

```bash
kubectl scale deployment matchmaker-engine-0 matchmaker-engine-1 matchmaker-engine-2 --replicas=1
```

liga as 3 de novo, com as filas vazias

```bash
kubectl rollout restart deployment match-router
```

reinicia o router tbm. tem q fazer isso pq o router guarda a época de cada partição, e se teve failover antes ele fica achando q a época 2 ainda vale

```bash
kubectl rollout status deployment match-router
```

espera o router novo ficar pronto

dps disso o port-forward do passo 1.6 morre (ele apontava pro pod antigo do router), então fecho ele com Ctrl+C e rodo de novo:

```bash
kubectl port-forward svc/match-router 8080:8080
```

e se os terminais de log pararam, rodo eles de novo tbm

---

## 6. teste de tolerância a falhas

### 6.1 deixar 3 jogadores esperando

```bash
k6 run load-tests/espera.js
```

entra 3 jogadores de PRATA, como a sala precisa de 5 eles ficam esperando na fila da engine-0 (até 60 s). a engine-0 replica esses 3 pra backup dela, q é a engine-1

### 6.2 derrubar a engine-0 (em outro terminal, enquanto eles esperam)

```bash
kubectl scale deployment matchmaker-engine-0 --replicas=0
```

desliga a engine-0, igual se a máquina dela tivesse caído

o q mostrar: em uns 2 s a engine-1 percebe q parou de chegar heartbeat e assume:
`no heartbeat from engine-0 for ... ms, taking over group 0 with epoch 2 (3 tickets kept)`
o "3 tickets kept" é a prova q os 3 jogadores não se perderam

uso `scale` e não `kubectl delete pod` pq o delete faz o kubernetes recriar o pod em menos de 2 s, antes da backup assumir, e aí a fila daquele grupo se perde

### 6.3 entrar mais 2 jogadores

```bash
k6 run -e MMR=703 -e PREFIX=novo --vus 2 --iterations 2 load-tests/sala.js
```

entra 2 jogadores de PRATA, o router já manda eles pra engine-1 (q agora é a primária do grupo 0)

o q mostrar:
- na engine-1: `match formed: group=0 epoch=2 ... players=[esp1, esp2, esp3, novo1, novo2]`
- no terminal do 6.1: os 3 q tavam esperando antes da queda tbm recebem o `READY_CHECK`

### 6.4 trazer a engine-0 de volta

```bash
kubectl scale deployment matchmaker-engine-0 --replicas=1
```

religa a engine-0. ela volta achando q ainda é a primária (o "zumbi"), mas a engine-1 responde com a época 2, q é maior

o q mostrar:
- na engine-0: `group 0 was taken over by engine-1 (epoch 2 > 1), stepping down`
- na engine-2 (q usa a engine-0 como backup): `backup ... is back` e `resynced with snapshot of group 2`

se quiser repetir o failover dps disso tem q fazer o passo 5 de novo

---

## 7. comandos q ajudam

ver todos os pods e em q nó tão:

```bash
kubectl get pods -o wide
```

ver detalhes de um pod q não sobe (erro de imagem, probe falhando):

```bash
kubectl describe pod NOME_DO_POD
```

ver as últimas linhas de cada engine de uma vez:

```bash
for i in 0 1 2; do kubectl logs deploy/matchmaker-engine-$i --tail=5; done
```

ver se o port-forward tá aberto (se não aparecer nada, roda o 1.6 de novo):

```bash
ss -ltnp | grep 8080
```

apagar o cluster no final:

```bash
k3d cluster delete matchmaking
```

---

## 8. resultados de referência

rodei tudo isso em 2026-12-07 nessa máquina, é o q deve aparecer:

| teste | resultado |
|---|---|
| pareamento | 5/5 `READY_CHECK` em PRATA, OURO e DIAMANTE, cada sala na sua engine |
| carga | 801 jogadores na fila, 0 erros, p95 da sessão 12,9 ms |
| balanceamento | router desviou 262 jogadores de OURO (162 pra engine-0, 100 pra engine-2); salas: engine-0 = 30, engine-1 = 105, engine-2 = 17 |
| failover | engine-1 assumiu ~1,8 s dps do scale, com os 3 tickets; sala `epoch=2` com os 5 jogadores e os 5 receberam `READY_CHECK` |
| zumbi | engine-0 voltou e se rebaixou (`stepping down`); engine-2 ressincronizou com ela |

os números de desvio e de salas mudam um pouco a cada execução, pq dependem de quando o router lê a carga (a cada 500 ms)
