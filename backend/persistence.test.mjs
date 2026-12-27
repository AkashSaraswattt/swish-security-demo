import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, sign } from 'node:crypto';
import { once } from 'node:events';
import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { createAntiCloneServer, defaultApproval } from './server.mjs';

const root = '/v1/anticlone', ping = '/v1/protected/ping', A = '/v1/anticlone/approvals', t0 = Date.UTC(2026, 0, 1);
const DEMO = 'swish-security-demo';

function device() {
    const { privateKey, publicKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
    return { publicKey: publicKey.export({ format: 'der', type: 'spki' }).toString('base64'), sign: x => sign('sha256', Buffer.from(x), privateKey).toString('base64') };
}

/** Starts a server on the given store file; call again with the same path to simulate a restart. */
async function start(t, storePath, opts = {}) {
    const server = createAntiCloneServer({ clock: () => t0, approval: { ...defaultApproval, reauthCooldownMs: 0 }, storePath, ...opts });
    server.listen(0, '127.0.0.1'); await once(server, 'listening');
    const close = () => new Promise(r => server.close(r)); t.after(close);
    const call = async (path, { method = 'POST', headers = {}, body } = {}) => {
        const r = await fetch(`http://127.0.0.1:${server.address().port}${path}`, { method, headers, body }); return { status: r.status, body: await r.json() };
    };
    return {
        close, call, port: server.address().port,
        async register(key, account = DEMO) {
            const nonce = (await call(`${root}/challenge`)).body.nonce;
            const r = await call(`${root}/register`, { headers: { 'X-User-Id': account }, body: JSON.stringify({ publicKey: key.publicKey, nonce,
                signature: key.sign(`register\n${account}\n${nonce}\n${key.publicKey}`), integrityToken: 'mock:pass', signals: {} }) });
            return { ...r, id: r.body.installId, key };
        },
        async as(inst, path, { method = 'POST', body = '', headers = {} } = {}) {
            const sec = t0 / 1000, digest = createHash('sha256').update(body).digest('base64');
            return call(path, { method, body: body || undefined, headers: { 'X-Install-Id': inst.id, 'X-Timestamp': String(sec),
                'X-Signature': inst.key.sign(`${method}\n${path}\n${sec}\n${digest}`), 'X-User-Id': DEMO, ...headers } });
        },
        async verify(inst) { const nonce = (await call(`${root}/challenge`)).body.nonce;
            return this.as(inst, `${root}/verify`, { body: JSON.stringify({ nonce, integrityToken: 'mock:pass', signals: {} }) }); },
    };
}
const store = () => join(mkdtempSync(join(tmpdir(), 'registry-')), 'registry.json');

test('restart keeps primary, approved, pending and revoked standing', async t => {
    const path = store(); let s = await start(t, path);
    const p = await s.register(device()), ok = await s.register(device()), pend = await s.register(device()), gone = await s.register(device());
    await s.as(ok, `${A}/request`); await s.as(pend, `${A}/request`); await s.as(gone, `${A}/request`);
    await s.as(p, `${A}/decide`, { body: JSON.stringify({ installId: ok.id, decision: 'approve' }) });
    await s.as(p, `${A}/decide`, { body: JSON.stringify({ installId: gone.id, decision: 'revoke' }) });
    await s.close();

    s = await start(t, path);                                            // restart
    assert.equal((await s.as(p, ping, { method: 'GET' })).status, 200);       // primary still approved
    assert.equal((await s.as(ok, ping, { method: 'GET' })).status, 200);      // approval kept
    const g = await s.as(pend, ping, { method: 'GET' });                      // pending stays unauthorised
    assert.equal(g.status, 403); assert.equal(g.body.code, 'APPROVAL_REQUIRED');
    assert.equal((await s.verify(pend)).status, 403);
    const r = await s.as(gone, ping, { method: 'GET' });                      // revoked stays revoked
    assert.equal(r.status, 403); assert.equal(r.body.reason, 'UNKNOWN_OR_REVOKED_INSTALL');
    assert.equal((await s.as(p, `${A}/pending`, { method: 'GET' })).body.pending.map(x => x.installId).join(), pend.id);  // request survived
});

test('after restart a re-registering unapproved install stays pending and cannot become primary', async t => {
    const path = store(); let s = await start(t, path);
    const p = await s.register(device()), second = device(); const sec = await s.register(second);
    assert.deepEqual([sec.body.status, sec.body.primary], ['pending', false]); await s.close();
    s = await start(t, path);
    const again = await s.register(second);                              // gateway re-registers on startup
    assert.deepEqual([again.body.status, again.body.primary], ['pending', false]);
    assert.equal((await s.verify(again)).status, 403);
    assert.equal((await s.as(p, ping, { method: 'GET' })).status, 200);
});

test('a stranger cannot claim primary after restart because the registry is not empty', async t => {
    const path = store(); let s = await start(t, path); await s.register(device()); await s.close();
    s = await start(t, path); const late = await s.register(device());
    assert.deepEqual([late.body.status, late.body.primary], ['pending', false]);
});

test('corrupt or unknown-format registry fails closed instead of starting empty', async t => {
    const path = store(); const s = await start(t, path); await s.register(device()); await s.close();
    for (const bad of ['{not json', '{"version":2,"installations":[]}', JSON.stringify({ version: 1, installations: [{ id: 'x', publicKey: 'AAAA', user: DEMO }] })]) {
        writeFileSync(path, bad);
        assert.throws(() => createAntiCloneServer({ storePath: path, approval: defaultApproval }));
    }
});

test('registry file holds public keys and standing only', async t => {
    const path = store(); const s = await start(t, path); await s.register(device()); await s.close();
    const j = JSON.parse(readFileSync(path, 'utf8')); assert.equal(j.installations.length, 1);
    assert.deepEqual(Object.keys(j.installations[0]).sort(), ['claims', 'id', 'primary', 'publicKey', 'requestedAt', 'revoked', 'status', 'user'].filter(k => k !== 'requestedAt' || 'requestedAt' in j.installations[0]).sort());
});

test('account isolation: other app accounts are refused and cannot revoke or share the demo registry', async t => {
    const path = store(); const s = await start(t, path, { allowedUsers: [DEMO] });
    const p = await s.register(device()), old = await s.register(device(), 'demo-user');
    assert.equal(old.status, 403); assert.equal(old.body.code, 'ACCOUNT_NOT_ALLOWED');
    // an older Host/Gateway recovery attempt cannot revoke the demo primary
    const rec = await s.call(`${root}/recovery/begin`, { headers: { 'X-User-Id': 'demo-user', 'X-Reauth': 'ok' } });
    assert.equal(rec.status, 403);
    // a spoofed account header on a signed request changes nothing: the install is bound to its registered account
    assert.equal((await s.as(p, ping, { method: "GET", headers: { "X-User-Id": "demo-user" } })).status, 200);
    assert.equal((await s.as(p, ping, { method: 'GET' })).status, 200);       // demo primary untouched
    assert.equal(JSON.parse(readFileSync(path, 'utf8')).installations.length, 1);
});

test('signed requests (no user header) from an install of another account are refused by an isolated backend', async t => {
    const path = store(); let s = await start(t, path);                         // open backend registers an older-app account
    const old = await s.register(device(), 'demo-user'); await s.close();
    s = await start(t, path, { allowedUsers: [DEMO] });                          // demo backend over the same file
    const r = await s.as(old, ping, { method: 'GET', headers: { 'X-User-Id': undefined } });
    assert.equal(r.status, 403); assert.equal(r.body.code, 'ACCOUNT_NOT_ALLOWED');
    const mine = await s.register(device());                                     // demo account registers as its own primary
    assert.deepEqual([mine.body.status, mine.body.primary], ['approved', true]);
    assert.equal((await s.as(mine, ping, { method: 'GET', headers: { 'X-User-Id': undefined } })).status, 200);
});

// ---- transactional persistence: a failed durable write must leave no trace in memory ----
import { existsSync, mkdirSync, rmSync } from 'node:fs';
const fault = path => mkdirSync(`${path}.tmp`);                       // a directory in the temp-file slot makes every write fail
const clearFault = path => rmSync(`${path}.tmp`, { recursive: true, force: true });
const decide = (s, p, id, decision) => s.as(p, `${A}/decide`, { body: JSON.stringify({ installId: id, decision }) });

test('failed approval write: HTTP 500, install stays pending in memory, after the fault clears and after restart, until a fresh approval succeeds', async t => {
    const path = store(); let s = await start(t, path);
    const p = await s.register(device()), sec = await s.register(device()); await s.as(sec, `${A}/request`);
    fault(path);
    const bad = await decide(s, p, sec.id, 'approve');
    assert.equal(bad.status, 500);
    clearFault(path);                                                    // fault gone: nothing must silently commit
    for (const r of [await s.as(sec, ping, { method: 'GET' }), await s.verify(sec)]) { assert.equal(r.status, 403); assert.equal(r.body.code, 'APPROVAL_REQUIRED'); }
    assert.equal(JSON.parse(readFileSync(path, 'utf8')).installations.find(i => i.id === sec.id).status, 'pending');
    await s.close(); s = await start(t, path);                           // restart: still pending
    assert.equal((await s.verify(sec)).status, 403);
    assert.equal((await decide(s, p, sec.id, 'approve')).status, 200);   // a fresh approval works
    assert.equal((await s.verify(sec)).status, 200);
});

test('failed registration write: no ghost install, nothing authorised, a later registration is unaffected', async t => {
    const path = store(); const s = await start(t, path); const first = device();
    fault(path);
    assert.equal((await s.register(first)).status, 500);
    clearFault(path);
    assert.equal((await s.as({ id: (await s.register(first)).id, key: first }, ping, { method: 'GET' })).status, 200);  // registers cleanly as primary now
    assert.equal(JSON.parse(readFileSync(path, 'utf8')).installations.length, 1);
});

test('failed registration cannot leave a half-registered primary that blocks or pre-approves the next install', async t => {
    const path = store(); const s = await start(t, path);
    const a = device(), b = device();
    fault(path); assert.equal((await s.register(a)).status, 500); clearFault(path);
    const rb = await s.register(b);                                      // b is the first successful install, so it is primary
    assert.deepEqual([rb.body.status, rb.body.primary], ['approved', true]);
    const ra = await s.register(a);                                      // a is now a second install
    assert.deepEqual([ra.body.status, ra.body.primary], ['pending', false]);
});

test('failed revocation write: previous standing is kept (still approved), then revoke succeeds on retry', async t => {
    const path = store(); const s = await start(t, path);
    const p = await s.register(device()), x = await s.register(device()); await s.as(x, `${A}/request`); await decide(s, p, x.id, 'approve');
    fault(path); assert.equal((await decide(s, p, x.id, 'revoke')).status, 500); clearFault(path);
    assert.equal((await s.as(x, ping, { method: 'GET' })).status, 200);  // unchanged: approved, not revoked, not half-revoked
    assert.equal((await decide(s, p, x.id, 'revoke')).status, 200);
    assert.equal((await s.as(x, ping, { method: 'GET' })).body.reason, 'UNKNOWN_OR_REVOKED_INSTALL');
});

test('failed recovery (migration) write: the old primary is not revoked and the new device is not registered', async t => {
    const path = store(); const s = await start(t, path);
    const p = await s.register(device()), nu = device();
    const token = (await s.call(`${root}/recovery/begin`, { headers: { 'X-User-Id': DEMO, 'X-Reauth': 'ok' } })).body.recoveryToken;
    const reg = async () => { const nonce = (await s.call(`${root}/challenge`)).body.nonce; return s.call(`${root}/register`, { headers: { 'X-User-Id': DEMO },
        body: JSON.stringify({ publicKey: nu.publicKey, nonce, signature: nu.sign(`register\n${DEMO}\n${nonce}\n${nu.publicKey}`), integrityToken: 'mock:pass', signals: {}, recoveryToken: token }) }); };
    fault(path); assert.equal((await reg()).status, 500); clearFault(path);
    assert.equal((await s.as(p, ping, { method: 'GET' })).status, 200);  // old primary survives the failed migration
    assert.equal(JSON.parse(readFileSync(path, 'utf8')).installations.filter(i => !i.revoked).length, 1);
});

test('failed write leaves no temp file behind (cleaned up) and concurrent registrations are all persisted exactly once', async t => {
    const path = store(); const s = await start(t, path);
    fault(path); await s.register(device()); clearFault(path); assert.equal(existsSync(`${path}.tmp`), false);
    const keys = Array.from({ length: 8 }, device), rs = await Promise.all(keys.map(k => s.register(k)));
    assert.ok(rs.every(r => r.status === 200 || r.status === 409));       // 3-install limit applies; none may be lost or corrupt
    const j = JSON.parse(readFileSync(path, 'utf8')); assert.equal(new Set(j.installations.map(i => i.id)).size, j.installations.length);
    assert.equal(j.installations.length, rs.filter(r => r.status === 200).length);
});

test('overlapping transactions: a failed write cannot roll back another request that committed in between (deterministic)', async t => {
    const { request } = await import('node:http');
    const path = store(); let s = await start(t, path);
    const p = await s.register(device()), a = await s.register(device()), b = await s.register(device());
    await s.as(a, `${A}/request`); await s.as(b, `${A}/request`);
    const port = s.port;
    // Request F (approve b) is held open mid-body so it starts first; request G (approve a) then commits; only afterwards F completes and its write fails.
    const sec = t0 / 1000, bodyF = JSON.stringify({ installId: b.id, decision: 'approve' }), pathD = `${A}/decide`;
    const sigF = p.key.sign(`POST\n${pathD}\n${sec}\n${createHash('sha256').update(bodyF).digest('base64')}`);
    let release;
    const F = new Promise((resolve, reject) => {
        const req = request({ host: '127.0.0.1', port, path: pathD, method: 'POST', headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(bodyF),
            'X-Install-Id': p.id, 'X-Timestamp': String(sec), 'X-Signature': sigF } }, res => { let d = ''; res.on('data', c => d += c); res.on('end', () => resolve({ status: res.statusCode, body: JSON.parse(d) })); });
        req.on('error', reject); req.write(bodyF.slice(0, 5)); release = () => req.end(bodyF.slice(5));
    });
    await new Promise(r => setTimeout(r, 50));                                     // F is now open, its body incomplete
    assert.equal((await decide(s, p, a.id, 'approve')).status, 200);               // G commits while F is in flight
    fault(path); release();                                                       // F completes into a failing store
    assert.equal((await F).status, 500); clearFault(path);
    assert.equal((await s.verify(a)).status, 200);                                  // G's approval was NOT undone
    assert.equal((await s.verify(b)).status, 403);                                  // F's own approval did not take effect
    await s.close(); s = await start(t, path);                                      // and G's approval survives a restart
    assert.equal((await s.verify(a)).status, 200); assert.equal((await s.verify(b)).status, 403);
});
