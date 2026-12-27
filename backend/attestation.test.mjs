import assert from 'node:assert/strict';
import { X509Certificate, generateKeyPairSync, sign } from 'node:crypto';
import { once } from 'node:events';
import { readdirSync, readFileSync } from 'node:fs';
import test from 'node:test';
import { pathToFileURL } from 'node:url';
import { createAntiCloneServer, demoApps } from './server.mjs';
import { googleRoots, verifyAttestation } from './attestation.mjs';

// ---- tiny DER builder to forge synthetic (test-only) attestation chains ----
const len = n => n < 128 ? Buffer.from([n]) : n < 256 ? Buffer.from([0x81, n]) : Buffer.from([0x82, n >> 8, n & 255]);
const der = (tag, ...c) => { const b = Buffer.concat(c); return Buffer.concat([Buffer.from([tag]), len(b.length), b]); };
const seq = (...c) => der(0x30, ...c), set = (...c) => der(0x31, ...c);
const int = n => der(0x02, Buffer.from(n < 128 ? [n] : [0, n]));
const octet = b => der(0x04, Buffer.from(b)), bool = v => der(0x01, Buffer.from([v ? 255 : 0])), enumv = n => der(0x0a, Buffer.from([n]));
const explicit = (n, ...c) => { const hi = n > 30 ? Buffer.from([0xbf, 0x80 | (n >> 7), n & 0x7f]) : Buffer.from([0xa0 | n]); const b = Buffer.concat(c); return Buffer.concat([hi, len(b.length), b]); };
const oid = hex => der(0x06, Buffer.from(hex, 'hex'));
const name = cn => seq(set(seq(oid('550403'), der(0x0c, Buffer.from(cn)))));
const utc = d => der(0x17, Buffer.from(d.toISOString().slice(2, 19).replace(/[-:T]/g, '') + 'Z'));
const ecdsa256 = seq(oid('2a8648ce3d040302'));

function cert({ subject, issuer, key, signer, ext, from = new Date('2026-01-01'), to = new Date('2036-01-01'), serial = 1 }) {
    const tbs = seq(explicit(0, int(2)), int(serial), ecdsa256, name(issuer), seq(utc(from), utc(to)), name(subject),
        Buffer.from(key.export({ type: 'spki', format: 'der' })), ...(ext ? [explicit(3, seq(seq(oid('2b06010401d679020111'), octet(ext))))] : []));
    return seq(tbs, ecdsa256, der(0x03, Buffer.concat([Buffer.from([0]), sign('sha256', tbs, { key: signer, dsaEncoding: 'der' })])));
}
const keyDescription = ({ level = 1, challenge, pkg = 'dev.demo.anticlonehost', digest = 'aa'.repeat(32), origin = 0, boot = 0 }) => seq(
    int(4), enumv(level), int(4), enumv(level), octet(challenge), octet(''), seq(),
    seq(explicit(702, int(origin)), explicit(704, seq(octet('k'), bool(true), enumv(boot), octet('h'))),
        explicit(709, octet(seq(set(seq(octet(pkg), int(1))), set(octet(Buffer.from(digest, 'hex'))))))));

const ec = () => generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
function build(over = {}) {
    const root = ec(), mid = ec(), leaf = ec();
    const challenge = over.challenge ?? 'nonce-1';
    const rootDer = cert({ subject: 'Test Root', issuer: 'Test Root', key: root.publicKey, signer: root.privateKey, serial: 1 });
    const midDer = cert({ subject: 'Test Mid', issuer: 'Test Root', key: mid.publicKey, signer: root.privateKey, serial: 2, from: over.from, to: over.to });
    const leafDer = cert({ subject: 'Leaf', issuer: 'Test Mid', key: leaf.publicKey, signer: over.leafSigner ?? mid.privateKey, serial: over.serial ?? 3,
        ext: keyDescription({ ...over, challenge }) });
    const pem = d => new X509Certificate(d).toString();
    return { chain: [leafDer, midDer, rootDer].map(d => d.toString('base64')), roots: [pem(rootDer)],
        spki: leaf.publicKey.export({ type: 'spki', format: 'der' }).toString('base64'), challenge };
}
const apps = { 'dev.demo.anticlonehost': ['aa'.repeat(32)] };
const gatewayPackage = 'dev.demo.swishsecuritydemo';   // default allow-list: this demo's package + approved debug signer
const approvedDebugSigner = 'bdf943267ecbffd6141c0f9be15e2f67840446341f9f4a11e0d502fc27d161c9';
const run = (b, over = {}, opts = {}) => verifyAttestation(b.chain, { challenge: over.challenge ?? b.challenge, publicKeySpkiB64: over.spki ?? b.spki, apps }, { roots: b.roots, ...opts });
const is = (v, result, code) => { assert.equal(v.code, code); assert.equal(v.result, result); };

test('valid hardware-level chain bound to challenge, key and our app is trusted', () => {
    const v = run(build());
    is(v, 'trusted', 'OK');
    assert.deepEqual(v.evidence.packages, ['dev.demo.anticlonehost']);
    assert.equal(v.evidence.verifiedBootState, 'Verified');
});

test('invalid evidence is untrusted', () => {
    const b = build();
    is(run(b, { challenge: 'other-nonce' }), 'untrusted', 'CHALLENGE_MISMATCH');
    is(run(b, { spki: build().spki }), 'untrusted', 'PUBLIC_KEY_MISMATCH');
    is(run(build({ pkg: 'com.lbe.parallel.intl' })), 'untrusted', 'UNEXPECTED_APP_OR_SIGNER');
    is(run(build({ digest: 'bb'.repeat(32) })), 'untrusted', 'UNEXPECTED_APP_OR_SIGNER');
    is(run(build({ origin: 2 })), 'untrusted', 'KEY_NOT_GENERATED_ON_DEVICE');
    is(run(build({ leafSigner: ec().privateKey })), 'untrusted', 'BROKEN_CHAIN_SIGNATURE');
    is(run(build({ to: new Date('2026-06-01') }), {}, { now: Date.UTC(2026, 11, 1) }), 'untrusted', 'CERT_NOT_VALID_NOW');
    is(run(build({ serial: 0x2a }), {}, { revoked: new Set(['2a']) }), 'untrusted', 'CERT_REVOKED');
    is(verifyAttestation(['AAAA'], { challenge: 'x', apps }), 'untrusted', 'MALFORMED_CHAIN');
});

test('unavailable or unprovable attestation is inconclusive, never trusted', () => {
    is(verifyAttestation([], { challenge: 'x', apps }), 'inconclusive', 'ATTESTATION_UNAVAILABLE');
    is(verifyAttestation(undefined, { challenge: 'x', apps }), 'inconclusive', 'ATTESTATION_UNAVAILABLE');
    const b = build();
    is(verifyAttestation(b.chain, { challenge: b.challenge, publicKeySpkiB64: b.spki, apps }), 'inconclusive', 'UNRECOGNIZED_ROOT'); // default = Google roots
    is(run(build({ level: 0 })), 'inconclusive', 'SOFTWARE_ONLY_ATTESTATION');
});

test('a forged package claim under an unrecognized root proves nothing (not trusted)', () => {
    const b = build({ pkg: 'dev.demo.anticlonehost' });
    assert.notEqual(verifyAttestation(b.chain, { challenge: b.challenge, publicKeySpkiB64: b.spki, apps }).result, 'trusted');
});

test('pinned Google roots load and are current', () => {
    assert.equal(googleRoots.length, 2);
    for (const p of googleRoots) assert.ok(Date.parse(new X509Certificate(p).validTo) > Date.now());
});

test('captured real chains (fixtures/) never classify as trusted unless the root is Google and claims match', () => {
    // Public repo: fixtures/ holds only sanitized/synthetic data (none today). Real device chains contain per-device attestation
    // serials, so they stay private; point ANTICLONE_PRIVATE_FIXTURES at that folder to run the real-chain regression locally.
    const dirs = [new URL('./fixtures/', import.meta.url), ...(process.env.ANTICLONE_PRIVATE_FIXTURES ? [pathToFileURL(process.env.ANTICLONE_PRIVATE_FIXTURES.replace(/[\\/]*$/, '/'))] : [])];
    const files = dirs.flatMap(dir => { try { return readdirSync(dir).filter(n => n.endsWith('.json')).map(n => new URL(n, dir)); } catch { return []; } });
    // Include the frozen Host pair here only for previously collected Host test fixtures.
    const archivedFixtureApps = { ...demoApps, 'dev.demo.anticlonehost': [approvedDebugSigner] };
    for (const file of files) {
        const n = file.pathname.split('/').pop();
        const f = JSON.parse(readFileSync(file, 'utf8'));
        const v = verifyAttestation(f.chain, { challenge: f.challenge, publicKeySpkiB64: f.publicKey, apps: archivedFixtureApps }, { now: Date.parse(f.capturedAt) });
        assert.equal(v.result, f.expectResult, `${n}: ${v.code}`);
        if (f.expectResult === 'trusted') {   // same real chain, hostile expectations
            const at = { now: Date.parse(f.capturedAt) };
            assert.equal(verifyAttestation(f.chain, { challenge: 'replayed-nonce', publicKeySpkiB64: f.publicKey, apps: archivedFixtureApps }, at).code, 'CHALLENGE_MISMATCH');
            assert.equal(verifyAttestation(f.chain, { challenge: f.challenge, publicKeySpkiB64: f.publicKey, apps: { 'com.lbe.parallel.intl': ['bdf943267ecbffd6141c0f9be15e2f67840446341f9f4a11e0d502fc27d161c9'] } }, at).code, 'UNEXPECTED_APP_OR_SIGNER');
            assert.equal(verifyAttestation(f.chain, { challenge: f.challenge, publicKeySpkiB64: f.publicKey, apps: archivedFixtureApps }, { now: Date.parse(f.capturedAt) + 20 * 365 * 864e5 }).code, 'CERT_NOT_VALID_NOW');
        }
    }
});

test('endpoint: verdict for a fresh diagnostic key; nonce is single-use; identities untouched', async t => {
    const roots = []; // filled once the nonce (hence the chain) exists
    const server = createAntiCloneServer({ attestationRoots: roots });
    server.listen(0, '127.0.0.1'); await once(server, 'listening'); t.after(() => new Promise(r => server.close(r)));
    const base = `http://127.0.0.1:${server.address().port}/v1/anticlone`;
    const post = async (p, body) => { const r = await fetch(base + p, { method: 'POST', body: JSON.stringify(body) }); return { status: r.status, body: await r.json() }; };
    const { body: { nonce } } = await post('/challenge', {});
    const good = build({ challenge: nonce, pkg: gatewayPackage, digest: approvedDebugSigner }); roots.push(...good.roots);
    const reported = { package: gatewayPackage, androidUser: 0, sdk: 37 };
    const send = (n, c = good.chain, k = good.spki) => post('/attest-diag', { nonce: n, chain: c, publicKey: k, reported });
    const r1 = await post('/attest-diag', { nonce, chain: good.chain, publicKey: good.spki, reported });
    assert.equal(r1.status, 200); assert.equal(r1.body.result, 'trusted', JSON.stringify(r1.body));
    assert.equal((await send(nonce)).status, 403);                       // reused nonce
    const n2 = (await post('/challenge', {})).body.nonce;
    assert.equal((await send(n2)).body.code, 'CHALLENGE_MISMATCH');      // chain bound to a different challenge
    const n3 = (await post('/challenge', {})).body.nonce;
    const r3 = await send(n3, []); assert.equal(r3.body.result, 'inconclusive');
    for (const [pkg, digest] of [
        ['dev.demo.anticlonehost', approvedDebugSigner], ['dev.demo.anticlonegateway', approvedDebugSigner],
        [gatewayPackage, 'bb'.repeat(32)]
    ]) {
        const { body: { nonce: next } } = await post('/challenge', {});
        const evidence = build({ challenge: next, pkg, digest });
        roots.push(...evidence.roots);
        const response = await send(next, evidence.chain, evidence.spki);
        assert.equal(response.status, 200);
        is(response.body, 'untrusted', 'UNEXPECTED_APP_OR_SIGNER');
    }
});
