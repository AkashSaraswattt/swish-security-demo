import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, sign } from 'node:crypto';
import { once } from 'node:events';
import test from 'node:test';
import { createAntiCloneServer, defaultApproval } from './server.mjs';

const root = '/v1/anticlone', ping = '/v1/protected/ping', A = '/v1/anticlone/approvals';
const t0 = Date.UTC(2026, 0, 1);

function device() {
    const { privateKey, publicKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
    return { publicKey: publicKey.export({ format: 'der', type: 'spki' }).toString('base64'), sign: x => sign('sha256', Buffer.from(x), privateKey).toString('base64') };
}

async function setup(t, approval = { ...defaultApproval, reauthCooldownMs: 3600_000 }) {
    let time = t0;
    const server = createAntiCloneServer({ clock: () => time, approval });
    server.listen(0, '127.0.0.1'); await once(server, 'listening'); t.after(() => new Promise(r => server.close(r)));
    const call = async (path, { method = 'POST', headers = {}, body } = {}) => {
        const r = await fetch(`http://127.0.0.1:${server.address().port}${path}`, { method, headers, body });
        return { status: r.status, body: await r.json() };
    };
    const api = {
        advance: ms => { time += ms; },
        async register(key, { account = 'u1', signals = {}, recoveryToken, token = 'mock:pass' } = {}) {
            const nonce = (await call(`${root}/challenge`)).body.nonce;
            const r = await call(`${root}/register`, { headers: { 'X-User-Id': account }, body: JSON.stringify({
                publicKey: key.publicKey, nonce, signature: key.sign(`register\n${account}\n${nonce}\n${key.publicKey}`), integrityToken: token, signals, recoveryToken }) });
            return { ...r, id: r.body.installId, key };
        },
        // signed request from an install
        async as(inst, path, { method = 'POST', body = '', headers = {} } = {}) {
            const sec = time / 1000, digest = createHash('sha256').update(body).digest('base64');
            return call(path, { method, body: body || undefined, headers: { 'X-Install-Id': inst.id, 'X-Timestamp': String(sec),
                'X-Signature': inst.key.sign(`${method}\n${path}\n${sec}\n${digest}`), ...headers } });
        },
        async verify(inst) { const nonce = (await call(`${root}/challenge`)).body.nonce;
            return api.as(inst, `${root}/verify`, { body: JSON.stringify({ nonce, integrityToken: 'mock:pass', signals: {} }) }); },
        call,
    };
    return api;
}

test('first install is the approved primary; additional installs are pending and gated, with a code distinct from the clone warning', async t => {
    const api = await setup(t);
    const p = await api.register(device()), second = await api.register(device());
    assert.deepEqual([p.body.status, p.body.primary, second.body.status, second.body.primary], ['approved', true, 'pending', false]);
    assert.equal((await api.as(p, ping, { method: 'GET' })).status, 200);
    for (const r of [await api.as(second, ping, { method: 'GET' }), await api.verify(second)]) {
        assert.equal(r.status, 403); assert.equal(r.body.code, 'APPROVAL_REQUIRED'); assert.equal(r.body.reason, undefined);
    }
});

test('primary approves a requesting install (key-signed); deny/revoke removes access', async t => {
    const api = await setup(t);
    const p = await api.register(device()), a = await api.register(device()), b = await api.register(device());
    assert.equal((await api.as(p, `${A}/pending`, { method: 'GET' })).body.pending.length, 0);  // nothing requested yet
    assert.equal((await api.as(a, `${A}/request`)).body.status, 'pending'); await api.as(b, `${A}/request`);
    const list = (await api.as(p, `${A}/pending`, { method: 'GET' })).body.pending;
    assert.deepEqual(list.map(x => x.installId).sort(), [a.id, b.id].sort());
    const decide = (inst, decision) => api.as(p, `${A}/decide`, { body: JSON.stringify({ installId: inst.id, decision }) });
    assert.equal((await decide(a, 'approve')).body.status, 'approved');
    assert.equal((await api.as(a, ping, { method: 'GET' })).status, 200);
    assert.equal((await decide(b, 'deny')).body.status, 'revoked');
    assert.equal((await api.as(b, ping, { method: 'GET' })).body.code, 'UNSUPPORTED_INSTANCE');   // revoked install: existing behaviour
    assert.equal((await decide(a, 'revoke')).body.status, 'revoked');
    assert.equal((await decide(p, 'revoke')).status, 400);                                          // primary cannot revoke itself this way
});

test('only the approved primary may approve: pending, approved-secondary and other accounts cannot', async t => {
    const api = await setup(t);
    const p = await api.register(device()), a = await api.register(device()), c = await api.register(device());
    await api.as(a, `${A}/request`); await api.as(c, `${A}/request`);
    const body = JSON.stringify({ installId: c.id, decision: 'approve' });
    assert.equal((await api.as(a, `${A}/decide`, { body })).body.code, 'PRIMARY_INSTALL_REQUIRED');      // pending approves another
    assert.equal((await api.as(a, `${A}/pending`, { method: 'GET' })).body.code, 'PRIMARY_INSTALL_REQUIRED');
    await api.as(p, `${A}/decide`, { body: JSON.stringify({ installId: a.id, decision: 'approve' }) });
    assert.equal((await api.as(a, `${A}/decide`, { body })).body.code, 'PRIMARY_INSTALL_REQUIRED');      // approved but not primary
    const other = await api.register(device(), { account: 'u2' });
    assert.equal(other.body.primary, true);
    assert.equal((await api.as(other, `${A}/decide`, { body })).status, 404);                              // another account's install
    assert.equal((await api.as(p, `${A}/decide`, { body: JSON.stringify({ installId: c.id, decision: 'approve' }) })).status, 200);
    assert.equal((await api.as(p, `${A}/decide`, { body: JSON.stringify({ installId: 'nope', decision: 'approve' }) })).status, 404);
});

test('approval requires an explicit request first; decisions are body-bound by the request signature', async t => {
    const api = await setup(t);
    const p = await api.register(device()), a = await api.register(device());
    const body = JSON.stringify({ installId: a.id, decision: 'approve' });
    assert.equal((await api.as(p, `${A}/decide`, { body })).status, 400);                                  // never requested
    // same signature, different body -> rejected by the signed-request middleware
    const sec = t0 / 1000, d = x => createHash('sha256').update(x).digest('base64');
    const sig = p.key.sign(`POST\n${A}/decide\n${sec}\n${d(body)}`);
    const tampered = await api.call(`${A}/decide`, { method: 'POST', body: JSON.stringify({ installId: a.id, decision: 'approve', x: 1 }),
        headers: { 'X-Install-Id': p.id, 'X-Timestamp': String(sec), 'X-Signature': sig } });
    assert.equal(tampered.body.reason, 'BAD_SIGNATURE');
});

test('re-auth approval needs fresh auth, a prior request and the cooldown', async t => {
    const api = await setup(t);
    await api.register(device()); const a = await api.register(device());
    const go = (h = { 'X-User-Id': 'u1', 'X-Reauth': 'ok' }) => api.as(a, `${A}/reauth`, { headers: h });
    assert.equal((await go({})).status, 401);
    assert.equal((await go()).body.code, 'REQUEST_FIRST');
    await api.as(a, `${A}/request`);
    const early = await go(); assert.equal(early.body.code, 'COOLDOWN'); assert.equal(early.body.retryAfterSec, 3600);
    assert.equal((await go({ 'X-User-Id': 'someone-else', 'X-Reauth': 'ok' })).status, 401);
    api.advance(3600_000);
    assert.equal((await go()).body.status, 'approved');
    assert.equal((await api.as(a, ping, { method: 'GET' })).status, 200);
});

test('work profiles are not auto-blocked: they pass through approval; auto mode is opt-in; weak integrity still applies', async t => {
    const api = await setup(t);
    await api.register(device());
    const w = await api.register(device(), { signals: { workProfile: true } });
    assert.equal(w.status, 200); assert.equal(w.body.status, 'pending');                                    // not rejected; needs approval
    assert.equal((await api.register(device(), { signals: { workProfile: true }, token: 'mock:basic' })).body.reason, 'PROFILE_WEAK_INTEGRITY');

    const auto = await setup(t, { ...defaultApproval, workProfile: 'auto' });
    await auto.register(device());
    assert.equal((await auto.register(device(), { signals: { workProfile: true } })).body.status, 'approved');
    assert.equal((await auto.register(device(), { signals: { secondaryProfile: true } })).body.status, 'pending'); // only work profile auto-approves
});

test('re-registering keeps standing; migration makes the new install primary and revokes the rest', async t => {
    const api = await setup(t);
    const p = await api.register(device()), a = await api.register(device());
    assert.equal((await api.register(a.key)).body.status, 'pending');                                         // same key again: still pending
    assert.equal((await api.register(p.key)).body.primary, true);
    const rec = await api.call(`${root}/recovery/begin`, { headers: { 'X-User-Id': 'u1', 'X-Reauth': 'ok' } });
    const fresh = await api.register(device(), { recoveryToken: rec.body.recoveryToken });
    assert.deepEqual([fresh.body.migrated, fresh.body.status, fresh.body.primary], [true, 'approved', true]);
    assert.equal((await api.as(p, ping, { method: 'GET' })).body.reason, 'UNKNOWN_OR_REVOKED_INSTALL');
});

test('policy off by default: every install approved (existing behaviour); approval routes absent', async t => {
    const api = await setup(t, null);
    await api.register(device()); const b = await api.register(device());
    assert.equal(b.body.status, undefined);
    assert.equal((await api.as(b, ping, { method: 'GET' })).status, 200);
    assert.equal((await api.as(b, `${A}/request`)).status, 404);
});
