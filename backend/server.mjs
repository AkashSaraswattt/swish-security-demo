import { createHash, createPublicKey, randomBytes, verify } from 'node:crypto';
import { createServer as createHttpServer } from 'node:http';
import { createServer as createHttpsServer } from 'node:https';
import { appendFileSync, closeSync, existsSync, fsyncSync, mkdirSync, openSync, readFileSync, renameSync, unlinkSync, writeFileSync, writeSync } from 'node:fs';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { verifyAttestation } from './attestation.mjs';

export const warning = 'Unsupported application instance. Please use the original application on your registered device.';
const root = '/v1/anticlone';
// virtualMapsHit (library-name match) is ADVISORY: reported, never counted as clone evidence.
const hardSignals = ['knownClonerHost', 'dataDirMismatch', 'processNameMismatch'];
const signalNames = [...hardSignals, 'virtualMapsHit', 'secondaryProfile', 'workProfile', 'emulator'];
const mockVerdicts = new Map([
    ['mock:pass', [true, true, true, true]], ['mock:basic', [true, true, false, true]],
    ['mock:fail', [true, false, false, true]], ['mock:unrecognized', [true, true, true, false]],
    ['mock:badnonce', [false, true, true, true]]
]);
const hash = value => createHash('sha256').update(value);
const reject = reason => [403, { code: 'UNSUPPORTED_INSTANCE', reason, message: warning }];
const error = (status, code) => [status, { code }];
const ok = payload => [200, payload];

function policyReason(token, signals) {
    const verdict = mockVerdicts.get(token);
    if (!verdict) return 'INTEGRITY_ERROR';
    const [nonceOk, basic, device, app] = verdict;
    if (!nonceOk) return 'INTEGRITY_NONCE';
    if (!basic) return 'INTEGRITY_DEVICE';
    if (!app) return 'INTEGRITY_APP';
    const hard = hardSignals.filter(signal => signals[signal] === true).length;
    if (hard >= 2) return 'CLONE_SIGNALS';
    if (hard === 1 && !device) return 'CLONE_SIGNAL_WEAK_INTEGRITY';
    if ((signals.secondaryProfile || signals.workProfile) && !device) return 'PROFILE_WEAK_INTEGRITY';
    return null;
}

function decodeBase64(value) {
    if (typeof value !== 'string' || !value) return null;
    const der = Buffer.from(value, 'base64');
    return der.toString('base64') === value ? der : null;
}

function validSignature(key, payload, signature) {
    const der = decodeBase64(signature);
    return der !== null && verify('sha256', Buffer.from(payload), { key, dsaEncoding: 'der' }, der);
}

function parseInstallKey(value) {
    const der = decodeBase64(value);
    if (!der) return null;
    try {
        const key = createPublicKey({ key: der, type: 'spki', format: 'der' });
        if (key.asymmetricKeyType !== 'ec' || key.asymmetricKeyDetails.namedCurve !== 'prime256v1') return null;
        if (!key.export({ type: 'spki', format: 'der' }).equals(der)) return null;
        return { key, id: hash(der).digest('hex').slice(0, 32) };
    } catch {
        return null;
    }
}

function jsonBody(body) {
    try {
        const value = JSON.parse(body.toString('utf8'));
        if (!value || typeof value !== 'object' || Array.isArray(value)) return null;
        const signals = value.signals ?? {};
        if (typeof signals !== 'object' || Array.isArray(signals) || signalNames.some(name =>
            signals[name] !== undefined && signals[name] !== null && typeof signals[name] !== 'boolean')) return null;
        for (const key of ['publicKey', 'nonce', 'integrityToken', 'signature', 'recoveryToken']) {
            if (value[key] !== undefined && value[key] !== null && typeof value[key] !== 'string') return null;
        }
        return { ...value, signals };
    } catch {
        return null;
    }
}

function expire(map, now) {
    for (const [token, entry] of map) if (entry.expires <= now) map.delete(token);
}

function issue(map, now, ttl, user) {
    expire(map, now);
    const token = randomBytes(32).toString('base64url');
    map.set(token, { expires: now + ttl, user });
    return token;
}

function consume(map, token, now, user) {
    const entry = map.get(token);
    map.delete(token);
    return entry && entry.expires > now && entry.user === user;
}

// Local-only mock auth and integrity. All state is discarded when the server exits.
// Apps whose Keystore attestation counts as "ours": package -> allowed signing-cert SHA-256 (hex). Default = this demo's debug cert.
// Primary-installation approval policy (OFF unless `approval` is given). This LIMITS ACCESS by additional installs; it does not detect cloning.
//   requireApproval: gate protected routes on status === 'approved'
//   workProfile: 'approval' (default; work profiles need approval like any install) | 'auto' (auto-approve when the CLIENT reports workProfile=true: weak, spoofable)
//   methods: ['primary'] approve from the primary install (key-signed); 'reauth' = fresh strong login (demo: X-Reauth) after reauthCooldownMs
/** IPv4 network helpers for the LAN-only restriction (IPv4-mapped IPv6 addresses are unwrapped). */
const ipv4 = a => { const m = /^(?:::ffff:)?(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(a ?? ''); return m && m.slice(1).every(n => Number(n) < 256) ? m.slice(1).reduce((x, n) => x * 256 + Number(n), 0) : null; };
export function inCidr(addr, cidr) {
    const [net, bits = '32'] = String(cidr).split('/'), a = ipv4(addr), n = ipv4(net), b = Number(bits);
    if (a === null || n === null || !Number.isInteger(b) || b < 0 || b > 32) return false;
    const mask = b === 0 ? 0 : (0xFFFFFFFF << (32 - b)) >>> 0;
    return ((a & mask) >>> 0) === ((n & mask) >>> 0);
}
export const isPrivateOrLoopback = a => ['10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16', '127.0.0.0/8'].some(c => inCidr(a, c));

export const defaultApproval = { requireApproval: true, workProfile: 'approval', methods: ['primary', 'reauth'], reauthCooldownMs: 24 * 3600_000, maxPending: 5 };
const approvalRequired = install => [403, { code: 'APPROVAL_REQUIRED', status: install.status,
    message: 'This installation must be approved from your primary device before it can access your account.' }];

export const demoApps = { 'dev.demo.swishsecuritydemo': ['bdf943267ecbffd6141c0f9be15e2f67840446341f9f4a11e0d502fc27d161c9'] };

/** Installation registry persistence (JSON, atomic replace). A missing file means first run; an unreadable or malformed file
 *  throws, so the server never starts with an empty registry that would let the next install become primary. */
function loadRegistry(path) {
    const map = new Map();
    if (!existsSync(path)) return map;
    const data = JSON.parse(readFileSync(path, 'utf8'));
    if (data?.version !== 1 || !Array.isArray(data.installations)) throw new Error('REGISTRY_CORRUPT');
    for (const r of data.installations) {
        const identity = parseInstallKey(r.publicKey);
        if (!identity || identity.id !== r.id || typeof r.user !== 'string') throw new Error('REGISTRY_CORRUPT');
        map.set(r.id, { key: identity.key, publicKey: r.publicKey, user: r.user, revoked: !!r.revoked, status: r.status === 'approved' ? 'approved' : 'pending',
            primary: !!r.primary, requestedAt: r.requestedAt, claims: r.claims ?? {} });
    }
    return map;
}
const serializeRegistry = map => JSON.stringify({ version: 1, installations: [...map].map(([id, i]) => ({ id, publicKey: i.publicKey, user: i.user, revoked: i.revoked,
    status: i.status, primary: i.primary, requestedAt: i.requestedAt, claims: i.claims })) }, null, 1);

export function createAntiCloneServer({ clock = Date.now, apps = demoApps, attestationRoots, evidenceLog = null, captureDir = null, approval = null, storePath = null, allowedUsers = null, tls = null, allow = null, log = null } = {}) {
    const installations = storePath ? loadRegistry(storePath) : new Map();
    let persisted = serializeRegistry(installations);
    function persist() {
        if (!storePath) return;
        const now = serializeRegistry(installations);
        if (now === persisted) return;
        const tmp = `${storePath}.tmp`;
        try {                                           // write + fsync a temp file, then atomically replace the registry
            const fd = openSync(tmp, 'w');
            try { writeSync(fd, now); fsyncSync(fd); } finally { closeSync(fd); }
            renameSync(tmp, storePath);
        } catch (e) { try { unlinkSync(tmp); } catch {} throw e; }
        persisted = now;
    }
    // Registry transactions (see the request handler): snapshot, route() mutation and persist() form one synchronous section. If the
    // durable write fails, the registry is restored to the snapshot, so a failed approval/registration/revocation never takes effect.
    const snapshot = () => new Map([...installations].map(([id, i]) => [id, { ...i, claims: { ...i.claims } }]));
    const restore = snap => { installations.clear(); for (const [id, i] of snap) installations.set(id, i); };
    const nonces = new Map();
    const recoveries = new Map();
    const seen = new Map();
    const skew = 300_000;

    // Approval endpoints. Callers are already authenticated by the signed-request middleware (key possession, replay, body hash).
    function approvals(path, id, install, body, now, req) {
        if (!approval?.requireApproval) return error(404, 'NOT_FOUND');
        const action = path.slice(`${root}/approvals/`.length);
        const mine = () => [...installations].filter(([, i]) => i.user === install.user && !i.revoked);
        if (action === 'request') {                      // a pending install asks to be approved
            if (install.status === 'approved') return ok({ status: 'approved' });
            if (!install.requestedAt) {
                if (mine().filter(([, i]) => i.status === 'pending' && i.requestedAt).length >= approval.maxPending) return error(429, 'TOO_MANY_PENDING');
                install.requestedAt = now;
            }
            return ok({ status: 'pending', requestedAt: install.requestedAt });
        }
        if (action === 'reauth') {                       // approve self after fresh strong auth + cooldown
            if (!approval.methods.includes('reauth')) return error(404, 'NOT_FOUND');
            if (req.headers['x-user-id'] !== install.user || req.headers['x-reauth'] !== 'ok') return error(401, 'REAUTH_REQUIRED');
            if (!install.requestedAt) return error(409, 'REQUEST_FIRST');
            if (now < install.requestedAt + approval.reauthCooldownMs) return [403, { code: 'COOLDOWN', retryAfterSec: Math.ceil((install.requestedAt + approval.reauthCooldownMs - now) / 1000) }];
            install.status = 'approved';
            return ok({ status: 'approved', via: 'reauth' });
        }
        if (!approval.methods.includes('primary') || !install.primary || install.status !== 'approved') return error(403, 'PRIMARY_INSTALL_REQUIRED');
        if (action === 'pending') {
            return ok({ pending: mine().filter(([, i]) => i.status === 'pending' && i.requestedAt)
                .map(([pid, i]) => ({ installId: pid, requestedAt: i.requestedAt, claims: i.claims })) }); // claims are client-reported
        }
        if (action === 'decide') {                       // body is covered by the request signature
            const input = jsonBody(body);
            const target = installations.get(input?.installId);
            if (!target || target.user !== install.user || target.revoked) return error(404, 'UNKNOWN_INSTALL');
            if (input.decision === 'approve' && target.requestedAt) target.status = 'approved';
            else if ((input.decision === 'deny' || input.decision === 'revoke') && !target.primary) target.revoked = true;
            else return error(400, 'BAD_DECISION');
            return ok({ installId: input.installId, status: target.revoked ? 'revoked' : target.status });
        }
        return error(404, 'NOT_FOUND');
    }

    function route(req, body) {
        const path = new URL(req.url, 'http://127.0.0.1').pathname;
        const now = clock();
        const user = req.headers['x-user-id'];
        const accountDenied = u => allowedUsers && !allowedUsers.includes(u) ? error(403, 'ACCOUNT_NOT_ALLOWED') : null;   // account isolation
        if (path === `${root}/challenge`) {
            // serverTime lets clients correct a skewed device clock before signing (requests allow +/-300 s).
            return ok({ nonce: issue(nonces, now, 120_000), expiresAt: Math.floor((now + 120_000) / 1000), serverTime: Math.floor(now / 1000) });
        }
        // Diagnostic only: verifies a FRESH test key's attestation. Never touches installations or policy.
        if (path === `${root}/attest-diag`) {
            const input = jsonBody(body);
            if (!input || typeof input.reported !== 'object') return error(400, 'BAD_REQUEST');
            if (!consume(nonces, input.nonce, now)) return reject('BAD_NONCE');
            const opts = { now, ...(attestationRoots && { roots: attestationRoots }) };
            const v = verifyAttestation(input.chain, { challenge: input.nonce, publicKeySpkiB64: input.publicKey, apps }, opts);
            const reported = { package: String(input.reported.package ?? '').slice(0, 120), androidUser: Number(input.reported.androidUser ?? -1),
                sdk: Number(input.reported.sdk ?? 0), clientError: input.reported.error ? String(input.reported.error).slice(0, 80) : undefined };
            if (evidenceLog) appendFileSync(evidenceLog, JSON.stringify({ at: new Date(now).toISOString(), reported, ...v }) + '\n');
            if (captureDir && Array.isArray(input.chain) && input.chain.length) {  // public certs only; for building test fixtures
                writeFileSync(new URL(`capture-${now}.json`, captureDir), JSON.stringify({ chain: input.chain, challenge: input.nonce, publicKey: input.publicKey,
                    capturedAt: new Date(now).toISOString(), expectResult: v.result }, null, 1));
            }
            return ok({ ...v, reported });
        }
        if (path === `${root}/recovery/begin`) {
            if (!user) return error(401, 'UNAUTHENTICATED');
            if (accountDenied(user)) return accountDenied(user);
            if (req.headers['x-reauth'] !== 'ok') return error(401, 'REAUTH_REQUIRED');
            return ok({ recoveryToken: issue(recoveries, now, 600_000, user) });
        }
        if (path === `${root}/register`) {
            if (!user) return error(401, 'UNAUTHENTICATED');
            if (accountDenied(user)) return accountDenied(user);
            const input = jsonBody(body);
            if (!input) return error(400, 'BAD_REQUEST');
            const identity = parseInstallKey(input.publicKey);
            if (!identity || !validSignature(identity.key, `register\n${user}\n${input.nonce ?? ''}\n${input.publicKey}`, input.signature)) {
                return reject('BAD_PROOF_OF_POSSESSION');
            }
            if (!consume(nonces, input.nonce, now)) return reject('BAD_NONCE');
            const decision = policyReason(input.integrityToken, input.signals);
            if (decision) return reject(decision);
            const previous = installations.get(identity.id);
            if (previous && previous.user !== user) return reject('KEY_BOUND_TO_OTHER_USER');
            const migrated = Boolean(input.recoveryToken);
            const account = [...installations].filter(([, install]) => install.user === user && !install.revoked);
            if (migrated) {
                if (!consume(recoveries, input.recoveryToken, now, user)) return reject('BAD_RECOVERY_TOKEN');
                for (const [id, install] of account) if (id !== identity.id) install.revoked = true;
            } else if (account.length >= 3) {
                return [409, { code: 'INSTALL_LIMIT', recovery: true, message: 'Device limit reached. Verify your identity to move to this device.' }];
            }
            let status = 'approved', primary = false;
            if (approval?.requireApproval) {
                const hasApproved = [...installations].some(([id, i]) => i.user === user && !i.revoked && i.status === 'approved' && id !== identity.id);
                if (previous && !previous.revoked) ({ status, primary } = previous);          // re-registration keeps its standing
                else if (migrated || !hasApproved) { status = 'approved'; primary = true; }   // first install, or migration after strong re-auth
                else if (approval.workProfile === 'auto' && input.signals.workProfile) status = 'approved';
                else status = 'pending';
            }
            const s = input.signals;
            installations.set(identity.id, { key: identity.key, publicKey: input.publicKey, user, revoked: false, status, primary, requestedAt: previous?.requestedAt,
                claims: { secondaryProfile: !!s.secondaryProfile, workProfile: !!s.workProfile, emulator: !!s.emulator } });
            return ok({ installId: identity.id, migrated, ...(approval && { status, primary }) });
        }
        if (path !== `${root}/verify` && path !== '/v1/protected/ping' && !path.startsWith(`${root}/approvals/`)) return error(404, 'NOT_FOUND');

        const { 'x-install-id': id, 'x-timestamp': timestamp, 'x-signature': signature } = req.headers;
        const seconds = Number(timestamp);
        if (!id || !signature || !/^-?\d+$/.test(timestamp ?? '') || !Number.isSafeInteger(seconds)) {
            return reject('MISSING_INSTALL_AUTH');
        }
        if (Math.abs(now - seconds * 1000) > skew) return reject('STALE_REQUEST');
        const install = installations.get(id);
        if (!install || install.revoked) return reject('UNKNOWN_OR_REVOKED_INSTALL');
        if (accountDenied(install.user)) return accountDenied(install.user);
        const canonical = `${req.method}\n${path}\n${timestamp}\n${hash(body).digest('base64')}`;
        if (!validSignature(install.key, canonical, signature)) return reject('BAD_SIGNATURE');
        expire(seen, now);
        if (seen.has(signature)) return reject('REPLAY');
        seen.set(signature, { expires: now + 2 * skew });
        const gated = approval?.requireApproval && install.status !== 'approved';
        if (path.startsWith(`${root}/approvals/`)) return approvals(path, id, install, body, now, req);
        if (gated) return approvalRequired(install);
        if (path === '/v1/protected/ping') return ok({ ok: true });
        const input = jsonBody(body);
        if (!input) return error(400, 'BAD_REQUEST');
        if (!consume(nonces, input.nonce, now)) return reject('BAD_NONCE');
        const decision = policyReason(input.integrityToken, input.signals);
        return decision ? reject(decision) : ok({ allowed: true, installId: id });
    }

    const server = (tls ? createHttpsServer : createHttpServer)({ ...(tls ?? {}), requestTimeout: 10_000, headersTimeout: 5_000 }, async (req, res) => {
        let status;
        let payload;
        let body = null;
        try {
            const chunks = [];
            let size = 0;
            for await (const chunk of req) {                // the only await: the body is fully read BEFORE the transaction starts
                size += chunk.length;
                if (size <= 1_048_576) chunks.push(chunk);
            }
            if (size <= 1_048_576) body = Buffer.concat(chunks);
        } catch { /* handled below as a failed request with no state change */ }
        // Transaction: from the snapshot to the response there is no await, so no other request can run in between. The snapshot is
        // taken here, after the body read, so a rollback can only ever undo this request's own changes, never another's commit.
        const before = snapshot();
        try {
            [status, payload] = body === null ? error(413, 'BODY_TOO_LARGE') : route(req, body);
            persist();                                      // 2xx is only sent after the durable write succeeded
        } catch {
            restore(before);                                // nothing from a failed request survives in memory
            [status, payload] = error(500, 'INTERNAL_ERROR');
        }
        log?.(`${new Date(clock()).toISOString().slice(11, 19)} ${req.socket.remoteAddress} ${req.method} ${req.url} -> ${status}${payload?.code ? ` ${payload.code}` : ""}${payload?.reason ? ` ${payload.reason}` : ""}`);   // no bodies, headers or keys
        if (!res.destroyed) {
            res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
            res.end(JSON.stringify(payload));
        }
    });
    // Client allow-list: connections from addresses outside the listed CIDRs are dropped before any TLS or HTTP processing.
    if (allow) server.prependListener('connection', socket => { if (!allow.some(c => inCidr(socket.remoteAddress, c))) socket.destroy(); });
    return server;
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
    const env = process.env, host = env.ANTICLONE_HOST ?? "127.0.0.1", port = Number(env.PORT ?? 8088);
    const loopback = inCidr(host, '127.0.0.0/8');
    // LAN safety rails: only a private IPv4 address may be bound (never 0.0.0.0 or a public address); a non-loopback bind requires TLS and a client allow-list.
    if (!isPrivateOrLoopback(host)) { console.error(`Refusing to bind ${host}: only private LAN or loopback IPv4 addresses are allowed.`); process.exit(2); }
    const tls = env.ANTICLONE_TLS_KEY && env.ANTICLONE_TLS_CERT ? { key: readFileSync(env.ANTICLONE_TLS_KEY), cert: readFileSync(env.ANTICLONE_TLS_CERT) } : null;
    const allow = env.ANTICLONE_ALLOW ? env.ANTICLONE_ALLOW.split(",").map(x => x.trim()).filter(Boolean) : null;
    if (!loopback && (!tls || !allow)) { console.error("A LAN bind requires TLS (ANTICLONE_TLS_KEY/ANTICLONE_TLS_CERT) and a client allow-list (ANTICLONE_ALLOW, e.g. 192.168.1.0/24)."); process.exit(2); }
    mkdirSync(new URL("./data/", import.meta.url), { recursive: true });
    createAntiCloneServer({ approval: env.ANTICLONE_APPROVAL ? { ...defaultApproval, reauthCooldownMs: Number(env.ANTICLONE_COOLDOWN_MS ?? 0) } : null,
        storePath: env.ANTICLONE_STORE ?? fileURLToPath(new URL("./data/registry.json", import.meta.url)), allowedUsers: (env.ANTICLONE_USERS ?? "swish-security-demo").split(","), tls, allow, log: console.log,
        evidenceLog: new URL("./attest-evidence.jsonl", import.meta.url), captureDir: (mkdirSync(new URL("./captures/", import.meta.url), { recursive: true }), new URL("./captures/", import.meta.url)) })
        .listen(port, host, () => console.log(`Anti-Clone test backend listening on ${tls ? "https" : "http"}://${host}:${port}` + (allow ? ` (clients: ${allow.join(", ")})` : "")));
}
