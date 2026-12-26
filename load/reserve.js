// Disputa por assentos. Suba a aplicação com os limites por IP afrouxados (só em ambiente de teste):
//   REGISTRATIONS_PER_HOUR=1000 RESERVATION_ATTEMPTS_PER_MINUTE=1000000 MAX_ACTIVE_PER_IP=100000 \
//   docker compose --profile app up --build
//   k6 run -e EVENT_ID=1 load/reserve.js
import http from 'k6/http';
import encoding from 'k6/encoding';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const EVENT_ID = Number(__ENV.EVENT_ID || 1);
const USERS = 50;

export const options = {
  vus: USERS,
  duration: __ENV.DURATION || '1m',
  thresholds: { 'http_req_duration{name:reserve}': ['p(95)<800'], checks: ['rate>0.99'] },
};

export function setup() {
  const password = 'senha-de-carga-123';
  const run = Date.now();
  const users = [];
  for (let i = 0; i < USERS; i++) {
    const email = `load-${run}-${i}@example.com`;
    const res = http.post(`${BASE}/api/users`, JSON.stringify({ email, password }),
      { headers: { 'Content-Type': 'application/json' } });
    if (res.status !== 201) throw new Error(`cadastro falhou: ${res.status}`);
    users.push('Basic ' + encoding.b64encode(`${email}:${password}`));
  }
  const seats = http.get(`${BASE}/api/events/${EVENT_ID}/seats`).json().map((s) => s.seatNumber);
  return { users, seats };
}

export default function ({ users, seats }) {
  const headers = { Authorization: users[(__VU - 1) % USERS], 'Content-Type': 'application/json' };
  const seatNumber = seats[Math.floor(Math.random() * seats.length)];
  const res = http.post(`${BASE}/api/reservations`, JSON.stringify({ eventId: EVENT_ID, seatNumber }),
    { headers, tags: { name: 'reserve' }, responseCallback: http.expectedStatuses(201, 400) });
  check(res, { 'reservou ou assento ocupado': (r) => r.status === 201 || r.status === 400 });
  if (res.status === 201) {
    http.del(`${BASE}/api/reservations/${res.json('reservationToken')}`, null,
      { headers, tags: { name: 'cancel' } });
  }
}
