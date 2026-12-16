/**
 * Demo delivery setup and live fraud demonstration.
 *
 *   DEMO-CLIENT1-NORMAL  client1, active, normal trajectory, for RAG/FAQ tests
 *   DEMO-CLIENT2-FRAUD   client2, active, teleport burst, for the fraud panel
 *
 * MODES
 *   node scripts/setup_demo_orders.js --prepare
 *       Deletes every delivery, creates the two orders, starts them, sends two
 *       normal fixes to each, and leaves both unflagged. Run this BEFORE the
 *       professor arrives: the admin screen shows AI ok on both rows.
 *
 *   node scripts/setup_demo_orders.js --drive
 *       Uses the existing two orders and sends six fixes each, printing the
 *       score and run-rule state after every fix. The fraud row becomes
 *       AI alert after three consecutive flagged fixes — this is the live
 *       demonstration of HOW detection happens, not just the result.
 *
 *   node scripts/setup_demo_orders.js
 *       Full reset + six fixes each (no separate prepare step).
 *
 * WARNING: --prepare and the default mode delete every existing delivery
 * through the admin API. Take a database backup first.
 */

const BASE = 'http://localhost:8080/api/v1';
const PASSWORD = 'password123';
const TARGET_LAT = 33.5891;
const TARGET_LNG = -7.6311;
const FIX_INTERVAL_MS = 10000;
const FIX_COUNT = 6;
const DRIFT_FIXES = 2;
const NORMAL_DESCRIPTION = 'DEMO-CLIENT1-NORMAL';
const FRAUD_DESCRIPTION = 'DEMO-CLIENT2-FRAUD';

const MODE = process.argv.includes('--drive')
  ? 'drive'
  : process.argv.includes('--prepare')
    ? 'prepare'
    : 'full';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const north = (m) => m / 111320;
const east = (lat, m) => m / (111320 * Math.cos((lat * Math.PI) / 180));

async function request(path, { method = 'GET', token, body } = {}) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  const response = await fetch(`${BASE}${path}`, {
    method,
    headers,
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = text;
  }
  return { status: response.status, ok: response.ok, data };
}

async function auth(email) {
  const response = await request('/auth/login', {
    method: 'POST',
    body: { email, password: PASSWORD },
  });
  if (!response.ok || !response.data?.token) {
    throw new Error(`login failed for ${email}: HTTP ${response.status}`);
  }
  return response.data.token;
}

function teleportPoint(j) {
  const sign = j % 2 === 0 ? 1 : -1;
  return {
    lat: TARGET_LAT + sign * north(2500),
    lng: TARGET_LNG + sign * east(TARGET_LAT, 1500),
  };
}

async function createDelivery(clientToken, description, pickupAddress, pickupLat) {
  const response = await request('/client/deliveries', {
    method: 'POST',
    token: clientToken,
    body: {
      description,
      pickupAddress,
      pickupLat,
      pickupLng: TARGET_LNG,
      dropoffAddress: `${description} dropoff`,
      dropoffLat: TARGET_LAT,
      dropoffLng: TARGET_LNG,
    },
  });
  if (!response.ok || !response.data?.id) {
    throw new Error(`create ${description} failed: HTTP ${response.status} ${JSON.stringify(response.data)}`);
  }
  return response.data.id;
}

async function assignAndStart(adminToken, courierToken, courierId, deliveryId) {
  const assign = await request(`/admin/deliveries/${deliveryId}/assign`, {
    method: 'PATCH',
    token: adminToken,
    body: { courierId },
  });
  if (!assign.ok) {
    throw new Error(`assign ${deliveryId} failed: HTTP ${assign.status} ${JSON.stringify(assign.data)}`);
  }
  const start = await request(`/courier/deliveries/${deliveryId}/status`, {
    method: 'PATCH',
    token: courierToken,
    body: { status: 'IN_TRANSIT' },
  });
  if (!start.ok) {
    throw new Error(`start ${deliveryId} failed: HTTP ${start.status} ${JSON.stringify(start.data)}`);
  }
}

async function broadcast(courierToken, deliveryId, lat, lng) {
  const response = await request(`/courier/deliveries/${deliveryId}/location`, {
    method: 'PATCH',
    token: courierToken,
    body: { latitude: lat, longitude: lng },
  });
  if (!response.ok) {
    throw new Error(`broadcast ${deliveryId} failed: HTTP ${response.status} ${JSON.stringify(response.data)}`);
  }
}

async function deliveries(adminToken) {
  const response = await request('/admin/deliveries', { token: adminToken });
  return Array.isArray(response.data) ? response.data : response.data?.content || [];
}

async function findExisting(adminToken) {
  const existing = await deliveries(adminToken);
  const normal = existing.find((item) => item.description === NORMAL_DESCRIPTION);
  const fraud = existing.find((item) => item.description === FRAUD_DESCRIPTION);
  if (!normal || !fraud) {
    throw new Error(`expected ${NORMAL_DESCRIPTION} and ${FRAUD_DESCRIPTION}; run --prepare first`);
  }
  return { normalId: normal.id, fraudId: fraud.id };
}

async function trail(adminToken, deliveryId) {
  const response = await request(`/admin/deliveries/${deliveryId}/fraud-trail`, { token: adminToken });
  if (response.status === 409) return null;
  if (!response.ok) {
    throw new Error(`fraud trail ${deliveryId} failed: HTTP ${response.status}`);
  }
  return response.data;
}

function lastPoint(trailData) {
  const points = trailData?.points || [];
  return points.length ? points[points.length - 1] : null;
}

function consecutiveFlags(trailData) {
  let run = 0;
  let best = 0;
  for (const point of trailData?.points || []) {
    run = point.fraud ? run + 1 : 0;
    best = Math.max(best, run);
  }
  return best;
}

function runFlagged(trailData) {
  const maxRun = consecutiveFlags(trailData);
  const hotSingle = (trailData?.points || []).some((point) => point.score >= 0.97);
  return maxRun >= 3 || hotSingle;
}

function describe(trailData) {
  const point = lastPoint(trailData);
  if (!point) return 'no trail yet';
  return `score=${point.score.toFixed(4)} fraud=${point.fraud} consecutive=${consecutiveFlags(trailData)} run=${runFlagged(trailData)}`;
}

async function summary(adminToken, normalId, fraudId) {
  const response = await request('/admin/deliveries/fraud-trails', { token: adminToken });
  const summaries = Array.isArray(response.data) ? response.data : response.data?.content || [];
  return {
    normal: summaries.find((item) => item.deliveryId === normalId),
    fraud: summaries.find((item) => item.deliveryId === fraudId),
  };
}

async function printProgress(adminToken, normalId, fraudId, label) {
  await sleep(400);
  const normalTrail = await trail(adminToken, normalId);
  const fraudTrail = await trail(adminToken, fraudId);
  console.log(`\n${label}`);
  console.log(`  normal: ${describe(normalTrail)}`);
  console.log(`  fraud : ${describe(fraudTrail)}`);
  if (runFlagged(fraudTrail)) {
    console.log('  >>> AI ALERT: the fraud run rule has fired');
  }
}

async function driveFixes(adminToken, courierToken, normalId, fraudId, count) {
  for (let i = 0; i < count; i++) {
    const remaining = 600 - i * 80;
    await broadcast(courierToken, normalId, TARGET_LAT - north(remaining), TARGET_LNG);

    if (i < DRIFT_FIXES) {
      await broadcast(courierToken, fraudId, TARGET_LAT - north(400) + north(i * 3), TARGET_LNG);
    } else {
      const point = teleportPoint(i - DRIFT_FIXES);
      await broadcast(courierToken, fraudId, point.lat, point.lng);
    }

    await printProgress(adminToken, normalId, fraudId, `fix ${i + 1}/${count}`);
    if (i < count - 1) await sleep(FIX_INTERVAL_MS);
  }
}

async function main() {
  const admin = await auth('admin@swift.com');
  const client1 = await auth('client1@swift.com');
  const client2 = await auth('client2@swift.com');
  const courier = await auth('courier1@swift.com');

  const couriers = await request('/admin/users/couriers', { token: admin });
  const courierList = Array.isArray(couriers.data) ? couriers.data : couriers.data?.content || [];
  const courier1 = courierList.find((item) => item.email === 'courier1@swift.com');
  if (!courier1) throw new Error('courier1@swift.com not found');

  let normalId;
  let fraudId;

  if (MODE === 'drive') {
    ({ normalId, fraudId } = await findExisting(admin));
    console.log(`Using existing orders: normal=${normalId} fraud=${fraudId}`);
    console.log('No delivery is deleted in --drive mode.');
  } else {
    const existing = await deliveries(admin);
    console.log(`Deleting ${existing.length} existing deliveries...`);
    for (const delivery of existing) {
      const deleted = await request(`/admin/deliveries/${delivery.id}`, {
        method: 'DELETE',
        token: admin,
      });
      console.log(`  ${delivery.id.slice(0, 8)} ${delivery.description || '(no description)'} -> HTTP ${deleted.status}`);
      if (!deleted.ok) {
        throw new Error(`could not delete ${delivery.id}: HTTP ${deleted.status}`);
      }
    }

    normalId = await createDelivery(
      client1,
      NORMAL_DESCRIPTION,
      'Demo client1 pickup',
      TARGET_LAT - north(800),
    );
    fraudId = await createDelivery(
      client2,
      FRAUD_DESCRIPTION,
      'Demo client2 pickup',
      TARGET_LAT - north(400),
    );

    await assignAndStart(admin, courier, courier1.id, normalId);
    await assignAndStart(admin, courier, courier1.id, fraudId);
    console.log(`\nCreated normal=${normalId} fraud=${fraudId}`);
  }

  if (MODE === 'prepare') {
    console.log('\nPreparing a clean baseline: two normal fixes each, no fraud.');
    await driveFixes(admin, courier, normalId, fraudId, 2);
    const before = await summary(admin, normalId, fraudId);
    console.log('\nBaseline summary:');
    console.log(`  client1 normal: flagged=${before.normal?.flagged} peakScore=${before.normal?.peakScore}`);
    console.log(`  client2 fraud : flagged=${before.fraud?.flagged} peakScore=${before.fraud?.peakScore}`);
    console.log('\nReady for the live demo.');
    console.log('In front of the professor, run: node scripts/setup_demo_orders.js --drive');
    console.log('Admin screen: http://localhost:3000/dashboard/deliveries');
    return;
  }

  console.log(`\nDriving ${FIX_COUNT} fixes each at ${FIX_INTERVAL_MS / 1000}s cadence...`);
  await driveFixes(admin, courier, normalId, fraudId, FIX_COUNT);

  const result = await summary(admin, normalId, fraudId);
  console.log('\nFinal summary:');
  console.log(`  client1 normal: flagged=${result.normal?.flagged} totalFixes=${result.normal?.totalFixes} peakScore=${result.normal?.peakScore}`);
  console.log(`  client2 fraud : flagged=${result.fraud?.flagged} totalFixes=${result.fraud?.totalFixes} peakScore=${result.fraud?.peakScore}`);

  if (!result.fraud || result.fraud.flagged !== true) {
    throw new Error('the client2 fraud order was not flagged by the run rule');
  }
  if (!result.normal || result.normal.flagged !== false) {
    throw new Error('the client1 normal order was unexpectedly flagged');
  }

  console.log('\nDemo data ready:');
  console.log(`  client1: ${NORMAL_DESCRIPTION} (${normalId})`);
  console.log(`  client2: ${FRAUD_DESCRIPTION}  (${fraudId})`);
  console.log('  admin: http://localhost:3000/dashboard/deliveries');
  console.log('  client1 login: client1@swift.com / password123');
  console.log('  client2 login: client2@swift.com / password123');
}

main().catch((error) => {
  console.error(`\nFAILED: ${error.message}`);
  process.exitCode = 1;
});
