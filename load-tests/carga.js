// carga da demo: muitos jogadores de OURO chegando aos poucos (40 por segundo durante 20 s)
// a engine-1 (OURO) enche e o router começa a desviar pras engines mais leves
import ws from 'k6/ws';
import { Counter } from 'k6/metrics';
const queued = new Counter('jogadores_queued');
const erros = new Counter('erros_join');
export const options = {
  scenarios: { ouro: { executor: 'constant-arrival-rate', rate: 40, timeUnit: '1s',
                       duration: '20s', preAllocatedVUs: 50 } },
};
export default function () {
  ws.connect('ws://localhost:8080/ws/matchmaking', {}, function (socket) {
    socket.on('open', () => socket.send(JSON.stringify({ type: 'JOIN',
      playerId: `k6-${__VU}-${__ITER}`, mmr: 1000 + Math.floor(Math.random() * 1000),
      region: 'br-sp', ts: Date.now() })));
    socket.on('message', (d) => { JSON.parse(d).type === 'QUEUED' ? queued.add(1) : erros.add(1); socket.close(); });
    socket.setTimeout(() => { erros.add(1); socket.close(); }, 5000);
  });
}
