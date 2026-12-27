import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, sign } from 'node:crypto';
import { once } from 'node:events';
import test from 'node:test';
import { createAntiCloneServer, warning } from './server.mjs';

const root = '/v1/anticlone';
const ping = '/v1/protected/ping';
const user = 'test-account';
const start = Date.UTC(2026, 0, 1);

function device() {
    const { privateKey, publicKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
    return {
        publicKey: publicKey.export({ format: 'der', type: 'spki' }).toString('base64'),
        sign: text => sign('sha256', Buffer.from(text), privateKey).toString('base64')
    };
}

async function setup(t) {
    let time = start;
    const server = createAntiCloneServer({ clock: () => time });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    t.after(() => new Promise(resolve => server.close(resolve)));
    async function request(path, { method = 'POST', headers = {}, body } = {}) {
        const response = await fetch(`http://127.0.0.1:${server.address().port}${path}`, { method, headers, body });
        return { status: response.status, body: await response.json() };
    }
    const challenge = async () => (await request(`${root}/challenge`)).body.nonce;
    async function register(key, options = {}) {
        const account = options.account ?? user;
        const nonce = options.nonce ?? await challenge();
        const { publicKey } = key;
        const signature = (options.signer ?? key).sign(`register\n${account}\n${nonce}\n${publicKey}`);
        return request(`${root}/register`, {
            headers: { 'X-User-Id': account },
            body: JSON.stringify({ publicKey, nonce, signature, integrityToken: options.token ?? 'mock:pass',
                signals: options.signals ?? {}, recoveryToken: options.recoveryToken })
        });
    }
    function signed(key, id, { path = ping, method = 'GET', body = '', seconds = time / 1000 } = {}) {
        const digest = createHash('sha256').update(body).digest('base64');
        return { method, body: body || undefined, headers: { 'X-Install-Id': id, 'X-Timestamp': String(seconds),
            'X-Signature': key.sign(`${method}\n${path}\n${seconds}\n${digest}`) } };
    }
    async function recovery(account = user) {
        return (await request(`${root}/recovery/begin`, { headers: { 'X-User-Id': account, 'X-Reauth': 'ok' } })).body.recoveryToken;
    }
    return { request, challenge, register, signed, recovery, advance: ms => { time += ms; } };
}

function rejected(result, reason) {
    assert.deepEqual(result, { status: 403, body: { code: 'UNSUPPORTED_INSTANCE', reason, message: warning } });
}

test('normal installation registers, signs a protected request, and verifies again', async t => {
    const api = await setup(t);
    const key = device();
    const { status, body: { installId } } = await api.register(key);
    assert.equal(status, 200);
    assert.equal((await api.request(ping, api.signed(key, installId))).status, 200);
    const path = `${root}/verify`;
    const body = JSON.stringify({ nonce: await api.challenge(), integrityToken: 'mock:pass' });
    assert.deepEqual(await api.request(path, api.signed(key, installId, { path, method: 'POST', body })), {
        status: 200, body: { allowed: true, installId }
    });
});

test('unsigned and unknown installations are rejected', async t => {
    const api = await setup(t);
    rejected(await api.request(ping), 'MISSING_INSTALL_AUTH');
    rejected(await api.request(ping, api.signed(device(), 'missing')), 'UNKNOWN_OR_REVOKED_INSTALL');
});

test('all mock integrity failures reject', async t => {
    const api = await setup(t);
    for (const [token, reason] of [
        ['mock:fail', 'INTEGRITY_DEVICE'], ['mock:badnonce', 'INTEGRITY_NONCE'],
        ['mock:unrecognized', 'INTEGRITY_APP'], ['invalid', 'INTEGRITY_ERROR']
    ]) rejected(await api.register(device(), { token }), reason);
});

test('clone signals reject with strong and weak integrity as specified', async t => {
    const api = await setup(t);
    rejected(await api.register(device(), { signals: { knownClonerHost: true, dataDirMismatch: true } }), 'CLONE_SIGNALS');
    rejected(await api.register(device(), { token: 'mock:basic', signals: { dataDirMismatch: true } }), 'CLONE_SIGNAL_WEAK_INTEGRITY');
    assert.equal((await api.register(device(), { signals: { knownClonerHost: true } })).status, 200);
});

test('library-name hits are advisory and never reject alone or paired with one hard signal', async t => {
    const api = await setup(t);
    assert.equal((await api.register(device(), { token: 'mock:basic', signals: { virtualMapsHit: true } })).status, 200);
    assert.equal((await api.register(device(), { signals: { virtualMapsHit: true, knownClonerHost: true } })).status, 200);
});

test('challenge reports server time so a skewed client clock can be corrected', async t => {
    const api = await setup(t);
    const key = device();
    const { body: { installId } } = await api.register(key);
    const { body: { serverTime } } = await api.request(`${root}/challenge`);
    assert.equal(serverTime, start / 1000);
    const fastClock = start / 1000 + 600; // device clock 10 minutes fast
    rejected(await api.request(ping, api.signed(key, installId, { seconds: fastClock })), 'STALE_REQUEST');
    const corrected = fastClock + (serverTime - fastClock);
    assert.equal((await api.request(ping, api.signed(key, installId, { seconds: corrected }))).status, 200);
});

test('legitimate secondary and managed profiles pass with strong integrity', async t => {
    const api = await setup(t);
    const signals = { secondaryProfile: true, workProfile: true, emulator: true };
    assert.equal((await api.register(device(), { signals })).status, 200);
    rejected(await api.register(device(), { signals, token: 'mock:basic' }), 'PROFILE_WEAK_INTEGRITY');
    assert.equal((await api.register(device(), { signals: { emulator: true }, token: 'mock:basic' })).status, 200);
});

test('wrong possession proof and reused or expired challenges reject', async t => {
    const api = await setup(t);
    const key = device();
    const nonce = await api.challenge();
    rejected(await api.register(key, { nonce, signer: device() }), 'BAD_PROOF_OF_POSSESSION');
    assert.equal((await api.register(key, { nonce })).status, 200);
    rejected(await api.register(key, { nonce }), 'BAD_NONCE');
    const expiring = await api.challenge();
    api.advance(120_000);
    rejected(await api.register(key, { nonce: expiring }), 'BAD_NONCE');
});

test('middleware rejects replay, stale requests, changed bodies, and a copied install ID', async t => {
    const api = await setup(t);
    const key = device();
    const { body: { installId } } = await api.register(key);
    const valid = api.signed(key, installId);
    assert.equal((await api.request(ping, valid)).status, 200);
    rejected(await api.request(ping, valid), 'REPLAY');
    rejected(await api.request(ping, api.signed(key, installId, { seconds: start / 1000 - 301 })), 'STALE_REQUEST');
    const post = api.signed(key, installId, { method: 'POST', body: '{}' });
    rejected(await api.request(ping, { ...post, body: '{"changed":true}' }), 'BAD_SIGNATURE');
    rejected(await api.request(ping, api.signed(device(), installId)), 'BAD_SIGNATURE');
});

test('keys cannot be registered to another account', async t => {
    const api = await setup(t);
    const key = device();
    assert.equal((await api.register(key)).status, 200);
    rejected(await api.register(key, { account: 'other' }), 'KEY_BOUND_TO_OTHER_USER');
});

test('recovery enforces reauth, account, one-time use, and integrity and revokes old installs', async t => {
    const api = await setup(t);
    const old = device();
    const { body: { installId } } = await api.register(old);
    for (let index = 0; index < 2; index++) assert.equal((await api.register(device())).status, 200);
    assert.equal((await api.register(device())).status, 409);
    assert.equal((await api.request(`${root}/recovery/begin`, { headers: { 'X-User-Id': user } })).body.code, 'REAUTH_REQUIRED');
    rejected(await api.register(device(), { recoveryToken: await api.recovery('other') }), 'BAD_RECOVERY_TOKEN');
    const recoveryToken = await api.recovery();
    const fresh = device();
    rejected(await api.register(fresh, { recoveryToken, token: 'mock:unrecognized' }), 'INTEGRITY_APP');
    assert.equal((await api.register(fresh, { recoveryToken })).body.migrated, true);
    rejected(await api.register(device(), { recoveryToken }), 'BAD_RECOVERY_TOKEN');
    rejected(await api.request(ping, api.signed(old, installId)), 'UNKNOWN_OR_REVOKED_INSTALL');
});
