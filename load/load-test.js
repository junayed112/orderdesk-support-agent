// F21 load test (U7). Run by load/run.sh inside the grafana/k6 container, against a throwaway
// compose project. Three scenarios run at the same time:
//   messages    - distinct customer messages (rules only: the load stack has no model key)
//   duplicates  - every event sent 3 times at once; it must be processed once
//   approvals   - refunds approved by 5 approvers at once; exactly one may win
// load/verify.sh then checks the database and the payment mock. This script also counts
// server errors (5xx) and contested approvals without exactly one winner.
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import encoding from 'k6/encoding';
import exec from 'k6/execution';

const BASE = __ENV.BASE_URL || 'http://app:8080';
const SECRET = __ENV.WEBHOOK_SECRET;
const APPROVER = __ENV.APPROVER_USER;
const APPROVER_PASSWORD = __ENV.APPROVER_PASSWORD;
const RATE = parseInt(__ENV.RATE || '10', 10);            // messages per second
const DUP_RATE = parseInt(__ENV.DUP_RATE || '2', 10);     // duplicated events per second
const DURATION = __ENV.DURATION || '60s';
const REFUNDS = JSON.parse(open('/out/refund-orders.json')); // [{tenant, orderId, phone}]
const RUN = __ENV.RUN_ID || 'run';

const serverErrors = new Counter('server_errors');
const wrongWinners = new Counter('approval_wrong_winners');
const approvalsContested = new Counter('approvals_contested');

// Real customers of data/orders.csv for lookups (tenant, phone, order).
const CUSTOMERS = [
  ['aurora', '+8801711000002', 'ORD-2002'],
  ['greenleaf', '+8801711000001', 'ORD-2003'],
  ['bytekart', '+8801711000003', 'ORD-2001'],
];

export const options = {
  scenarios: {
    messages: { executor: 'constant-arrival-rate', exec: 'message', rate: RATE, timeUnit: '1s',
      duration: DURATION, preAllocatedVUs: 20, maxVUs: 100 },
    duplicates: { executor: 'constant-arrival-rate', exec: 'duplicate', rate: DUP_RATE, timeUnit: '1s',
      duration: DURATION, preAllocatedVUs: 10, maxVUs: 50 },
    approvals: { executor: 'shared-iterations', exec: 'approve', vus: Math.min(5, REFUNDS.length || 1),
      iterations: REFUNDS.length || 1, startTime: '5s', maxDuration: '2m' },
  },
  thresholds: {
    server_errors: ['count==0'],
    approval_wrong_winners: ['count==0'],
    http_req_duration: ['p(95)<15000'],
  },
};

function headers() {
  return { 'Content-Type': 'application/json', 'X-Webhook-Secret': SECRET };
}

function count5xx(res) {
  if (res.status >= 500) {
    serverErrors.add(1);
    console.warn(`5xx: ${res.request.method} ${res.url} -> ${res.status} ${String(res.body).slice(0, 300)}`);
  }
}

function event(id, tenant, from, seq, text) {
  return JSON.stringify({ event_id: id, tenant, from, seq, sent_at: new Date().toISOString(), text });
}

let seqBase = Date.now();

export function message() {
  const n = __ITER;
  let body;
  if (n % 2 === 0) {
    // A new customer every time (no order found: a polite answer, maybe a handover).
    const phone = '+8801799' + String(100000 + ((__VU * 100000 + n) % 900000)).padStart(6, '0');
    body = event(`load-${RUN}-m-${__VU}-${n}`, 'aurora', phone, 1, 'ORD-2001 er status ki?');
  } else {
    const [tenant, phone, order] = CUSTOMERS[n % CUSTOMERS.length];
    // Increasing seq per customer, so messages mostly arrive in order.
    const seq = Math.max(1, Math.floor((Date.now() - seqBase) / 10) + __VU);
    body = event(`load-${RUN}-m-${__VU}-${n}`, tenant, phone, seq, `${order} er status ki?`);
  }
  const res = http.post(`${BASE}/webhook`, body, { headers: headers(), timeout: '30s' });
  count5xx(res);
  check(res, { 'message 200/202': (r) => r.status === 200 || r.status === 202 });
}

export function duplicate() {
  const id = `load-${RUN}-d-${__VU}-${__ITER}`;
  const phone = '+8801798' + String(100000 + ((__VU * 100000 + __ITER) % 900000)).padStart(6, '0');
  const body = event(id, 'bytekart', phone, 1, 'ORD-2001 kobe asbe?');
  const req = { method: 'POST', url: `${BASE}/webhook`, body, params: { headers: headers(), timeout: '30s' } };
  const res = http.batch([req, req, req]);
  res.forEach((r) => {
    count5xx(r);
    check(r, { 'duplicate 200/202': (x) => x.status === 200 || x.status === 202 });
  });
}

export function setup() {
  // One refund request per synthetic order (rules: damaged -> waits for a person), then the ids.
  for (const o of REFUNDS) {
    const res = http.post(`${BASE}/webhook`,
      event(`load-${RUN}-r-${o.orderId}`, o.tenant, o.phone, 1, `${o.orderId} arrived damaged, refund please`),
      { headers: headers(), timeout: '30s' });
    count5xx(res);
  }
  const auth = { Authorization: 'Basic ' + encoding.b64encode(`${APPROVER}:${APPROVER_PASSWORD}`) };
  const ids = [];
  for (const tenant of [...new Set(REFUNDS.map((o) => o.tenant))]) {
    const res = http.get(`${BASE}/api/approvals?tenant=${tenant}`, { headers: auth });
    count5xx(res);
    if (res.status === 200) {
      for (const item of res.json()) {
        if (REFUNDS.some((o) => o.tenant === item.tenant && o.orderId === item.orderId)) {
          ids.push(item.refundId);
        }
      }
    }
  }
  return { ids, auth };
}

export function approve(data) {
  // The iteration number across all VUs (__ITER counts per VU): each refund is contested once.
  const id = data.ids[exec.scenario.iterationInTest];
  if (!id) {
    return;
  }
  const req = { method: 'POST', url: `${BASE}/api/approvals/${id}/decision`,
    body: JSON.stringify({ decision: 'APPROVE', reason: 'load test' }),
    params: { headers: Object.assign({ 'Content-Type': 'application/json' }, data.auth), timeout: '30s' } };
  const res = http.batch([req, req, req, req, req]);
  let winners = 0;
  res.forEach((r) => {
    count5xx(r);
    if (r.status === 200) {
      winners++;
    }
  });
  approvalsContested.add(1);
  if (winners !== 1) {
    wrongWinners.add(1);
  }
}

function metric(data, name, field) {
  const m = data.metrics[name];
  return m ? (m.values[field] || 0) : 0;
}

export function handleSummary(data) {
  const lines = [
    `requests\t${metric(data, 'http_reqs', 'count')}`,
    `server_errors\t${metric(data, 'server_errors', 'count')}`,
    `approvals_contested\t${metric(data, 'approvals_contested', 'count')}`,
    `approval_wrong_winners\t${metric(data, 'approval_wrong_winners', 'count')}`,
    `p50_ms\t${Math.round(metric(data, 'http_req_duration', 'med'))}`,
    `p95_ms\t${Math.round(metric(data, 'http_req_duration', 'p(95)'))}`,
    `max_ms\t${Math.round(metric(data, 'http_req_duration', 'max'))}`,
  ];
  return {
    '/out/k6-counts.tsv': lines.join('\n') + '\n',
    '/out/k6-summary.json': JSON.stringify(data, null, 2),
    stdout: lines.join('\n') + '\n',
  };
}
