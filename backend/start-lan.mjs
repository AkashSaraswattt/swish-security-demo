// Starts the demo backend for LAN use:  node backend/start-lan.mjs   (or start-demo.cmd)
// Binds ONLY to this computer's private Wi-Fi/LAN IPv4 address over TLS, accepts only clients from the same subnet,
// keeps approval + persistent registry on, and never listens on 0.0.0.0 or a public address.
import { execFileSync, spawn } from 'node:child_process';
import { X509Certificate } from 'node:crypto';
import { copyFileSync, existsSync, mkdirSync, readFileSync } from 'node:fs';
import { networkInterfaces } from 'node:os';
import { fileURLToPath } from 'node:url';
import { isPrivateOrLoopback } from './server.mjs';

const here = p => fileURLToPath(new URL(p, import.meta.url));
const port = process.env.PORT ?? '8443';

const bits = mask => mask.split('.').reduce((n, o) => n + Number(o).toString(2).replace(/0/g, '').length, 0);
const candidates = Object.entries(networkInterfaces()).flatMap(([name, list]) => (list ?? [])
    .filter(i => i.family === 'IPv4' && !i.internal && isPrivateOrLoopback(i.address) && !i.address.startsWith('169.254.'))
    .map(i => ({ name, address: i.address, cidr: `${i.address.split('.').slice(0, 3).join('.')}.0/${bits(i.netmask)}`, netmask: i.netmask })));
const pick = candidates.find(c => /wi-?fi|wlan|wireless/i.test(c.name)) ?? candidates[0];
if (!pick) { console.error('No private LAN/Wi-Fi IPv4 address found. Connect to your Wi-Fi first.'); process.exit(1); }
// Network of the host address (mask applied), so the allow-list is the real subnet.
const net = pick.address.split('.').map((o, i) => Number(o) & Number(pick.netmask.split('.')[i])).join('.');
const allow = `${net}/${bits(pick.netmask)}`;

const tlsDir = here('./data/tls/'), key = tlsDir + 'key.pem', cert = tlsDir + 'cert.pem', appCert = here('../app/src/main/res/raw/demo_backend_cert.pem');
const hasIp = () => existsSync(cert) && new X509Certificate(readFileSync(cert)).subjectAltName?.includes(`IP Address:${pick.address}`);
if (!hasIp()) {
    mkdirSync(tlsDir, { recursive: true });
    const openssl = ['openssl', 'C:/Program Files/Git/usr/bin/openssl.exe', 'C:/msys64/ucrt64/bin/openssl.exe'].find(c => { try { execFileSync(c, ['version'], { stdio: 'ignore' }); return true; } catch { return false; } });
    if (!openssl) { console.error('openssl not found; cannot create the demo certificate for ' + pick.address); process.exit(1); }
    execFileSync(openssl, ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1', '-nodes', '-keyout', key, '-out', cert, '-days', '800',
        '-subj', '/CN=swish-security-demo-backend', '-addext', `subjectAltName=IP:${pick.address},IP:127.0.0.1,DNS:localhost`, '-addext', 'keyUsage=digitalSignature', '-addext', 'extendedKeyUsage=serverAuth'],
        { stdio: 'ignore', env: { ...process.env, MSYS_NO_PATHCONV: '1', MSYS2_ARG_CONV_EXCL: '*' } });
    copyFileSync(cert, appCert);
    console.log(`\nNew certificate created for ${pick.address}.\nThe app trusts a pinned certificate, so REBUILD AND REINSTALL the app:\n  gradle -PdemoBackendUrl=https://${pick.address}:${port} :app:assembleDebug\n`);
}

console.log(`Interface ${pick.name}: https://${pick.address}:${port}  clients allowed: ${allow}`);
console.log(`App backend URL: https://${pick.address}:${port}\nPress Ctrl+C to stop.\n`);
spawn(process.execPath, [here('./server.mjs')], { stdio: 'inherit', env: { ...process.env, ANTICLONE_APPROVAL: '1', ANTICLONE_COOLDOWN_MS: process.env.ANTICLONE_COOLDOWN_MS ?? '0',
    ANTICLONE_HOST: pick.address, PORT: port, ANTICLONE_ALLOW: allow, ANTICLONE_TLS_KEY: key, ANTICLONE_TLS_CERT: cert } })
    .on('exit', code => process.exit(code ?? 0));
