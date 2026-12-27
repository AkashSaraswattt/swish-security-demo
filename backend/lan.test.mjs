import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { once } from 'node:events';
import { mkdtempSync, readFileSync } from 'node:fs';
import { request } from 'node:https';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { createAntiCloneServer, inCidr, isPrivateOrLoopback } from './server.mjs';

test('CIDR matching and private-range check', () => {
    assert.ok(inCidr('192.168.1.6', '192.168.1.0/24')); assert.ok(inCidr('::ffff:192.168.1.6', '192.168.1.0/24'));
    assert.ok(!inCidr('192.168.2.6', '192.168.1.0/24')); assert.ok(!inCidr('8.8.8.8', '192.168.1.0/24')); assert.ok(inCidr('1.2.3.4', '0.0.0.0/0'));
    assert.ok(!inCidr('garbage', '192.168.1.0/24')); assert.ok(!inCidr('192.168.1.1', '192.168.1.0/33'));
    for (const a of ['10.1.2.3', '172.16.0.1', '172.31.255.255', '192.168.1.9', '127.0.0.1']) assert.ok(isPrivateOrLoopback(a), a);
    for (const a of ['0.0.0.0', '8.8.8.8', '172.32.0.1', '169.254.1.1', '100.64.0.1', 'x']) assert.ok(!isPrivateOrLoopback(a), a);
});

const cli = env => spawnSync(process.execPath, [new URL('./server.mjs', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1')], { env: { ...process.env, ...env }, encoding: 'utf8', timeout: 5000 });

test('CLI refuses wildcard/public binds and LAN binds without TLS or an allow-list', () => {
    for (const host of ['0.0.0.0', '8.8.8.8']) { const r = cli({ ANTICLONE_HOST: host, PORT: '0' }); assert.equal(r.status, 2); assert.match(r.stderr, /only private LAN or loopback/); }
    const r = cli({ ANTICLONE_HOST: '192.168.1.9', PORT: '0' }); assert.equal(r.status, 2); assert.match(r.stderr, /requires TLS/);
});

let haveOpenssl = true;
try { execFileSync('openssl', ['version'], { stdio: 'ignore' }); } catch { haveOpenssl = false; }

test('TLS server with client allow-list: allowed client connects over verified TLS, other addresses are dropped', { skip: !haveOpenssl && 'openssl not available' }, async t => {
    const dir = mkdtempSync(join(tmpdir(), 'tls-')), key = join(dir, 'k.pem'), cert = join(dir, 'c.pem');
    execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1', '-nodes', '-keyout', key, '-out', cert, '-days', '2', '-subj', '/CN=test', '-addext', 'subjectAltName=IP:127.0.0.1'], { stdio: 'ignore' });
    const serve = async allow => { const s = createAntiCloneServer({ tls: { key: readFileSync(key), cert: readFileSync(cert) }, allow }); s.listen(0, '127.0.0.1'); await once(s, 'listening'); t.after(() => new Promise(r => s.close(r))); return s.address().port; };
    const get = (port, ca) => new Promise((resolve, reject) => { const r = request({ host: '127.0.0.1', port, path: '/v1/anticlone/challenge', method: 'POST', ca }, res => { let d = ''; res.on('data', c => d += c); res.on('end', () => resolve({ status: res.statusCode, body: JSON.parse(d) })); }); r.on('error', reject); r.end(); });
    const ok = await get(await serve(['127.0.0.0/8']), readFileSync(cert)); assert.equal(ok.status, 200); assert.ok(ok.body.nonce);
    await assert.rejects(get(await serve(['127.0.0.0/8']), undefined), /self-signed|unable to verify|certificate/i);      // not trusted without the pinned cert
    await assert.rejects(get(await serve(['192.168.9.0/24']), readFileSync(cert)), /ECONNRESET|socket hang up|EPIPE/);       // client outside allow-list dropped
});
