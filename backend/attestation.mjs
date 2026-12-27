// Local server-side verifier for Android Keystore key attestation.
// Based on https://developer.android.com/privacy-and-security/security-key-attestation (chain, KeyDescription schema).
// Result classes: trusted | untrusted | inconclusive. Revocation list: NOT fetched here (see `revoked` option).
import { X509Certificate, createPublicKey } from 'node:crypto';
import { readFileSync } from 'node:fs';

export const googleRoots = JSON.parse(readFileSync(new URL('./google-attestation-roots.json', import.meta.url), 'utf8')).roots;
const KEY_DESCRIPTION_OID = '1.3.6.1.4.1.11129.2.1.17';
export const levels = ['Software', 'TrustedEnvironment', 'StrongBox'];
const bootStates = ['Verified', 'SelfSigned', 'Unverified', 'Failed'];

// ---- minimal DER reader ----
function read(buf, pos = 0) {
    const first = buf[pos]; let tagNumber = first & 0x1f, p = pos + 1;
    if (tagNumber === 0x1f) { tagNumber = 0; do { tagNumber = (tagNumber << 7) | (buf[p] & 0x7f); } while (buf[p++] & 0x80); }
    let len = buf[p++];
    if (len & 0x80) { const n = len & 0x7f; len = 0; for (let i = 0; i < n; i++) len = len * 256 + buf[p++]; }
    if (p + len > buf.length) throw new Error('DER overrun');
    return { cls: first >> 6, constructed: !!(first & 0x20), tag: tagNumber, value: buf.subarray(p, p + len), end: p + len };
}
const children = buf => { const out = []; for (let p = 0; p < buf.length;) { const n = read(buf, p); out.push(n); p = n.end; } return out; };
const int = n => n.value.reduce((a, b) => a * 256 + b, 0);

function parseAuthList(buf) {
    const r = {};
    for (const item of children(buf)) {
        const inner = item.value.length ? read(item.value) : null;
        if (!inner) continue;
        if (item.tag === 1) r.purpose = children(inner.value).map(int);
        else if (item.tag === 702) r.origin = int(inner);
        else if (item.tag === 706) r.osPatchLevel = int(inner);
        else if (item.tag === 704) {
            const f = children(inner.value); // verifiedBootKey, deviceLocked, verifiedBootState, hash. Boot key / hash intentionally not read.
            r.deviceLocked = f[1]?.value[0] !== 0; r.verifiedBootState = bootStates[int(f[2])] ?? 'Unknown';
        } else if (item.tag === 709) {
            const [pkgs, digests] = children(read(inner.value).value); // AttestationApplicationId
            r.packages = children(pkgs.value).map(pi => { const [name, ver] = children(pi.value); return { name: name.value.toString('utf8'), version: int(ver) }; });
            r.signerDigests = children(digests.value).map(d => d.value.toString('hex'));
        }
    }
    return r;
}

export function parseKeyDescription(der) {
    const f = children(read(der).value);
    const sw = parseAuthList(f[6].value), tee = parseAuthList(f[7].value);
    return {
        attestationVersion: int(f[0]), attestationSecurityLevel: levels[int(f[1])] ?? 'Unknown',
        keymasterSecurityLevel: levels[int(f[3])] ?? 'Unknown', challenge: Buffer.from(f[4].value),
        // Per docs, app id / boot state are in teeEnforced on TEE devices, softwareEnforced otherwise: merge, tee wins.
        auth: { ...sw, ...tee },
    };
}

const verdict = (result, code, details = {}) => ({ result, code, ...details });

/**
 * @param chainB64 leaf-first base64 DER certificates (as the app sends)
 * @param expect { challenge: Buffer|string, publicKeySpkiB64: string, apps: {pkg: [signerSha256Hex]} }
 * @param opts { roots (PEM[]), now (ms), revoked (Set of lowercase hex serials) }
 */
export function verifyAttestation(chainB64, expect, { roots = googleRoots, now = Date.now(), revoked = new Set() } = {}) {
    if (!Array.isArray(chainB64) || chainB64.length === 0) return verdict('inconclusive', 'ATTESTATION_UNAVAILABLE');
    let certs;
    try { certs = chainB64.map(b => new X509Certificate(Buffer.from(b, 'base64'))); }
    catch { return verdict('untrusted', 'MALFORMED_CHAIN'); }
    const checks = {};

    // 1. Chain integrity: every cert signed by the next, all currently valid, none revoked.
    for (let i = 0; i < certs.length - 1; i++) if (!certs[i].verify(certs[i + 1].publicKey)) return verdict('untrusted', 'BROKEN_CHAIN_SIGNATURE', { index: i });
    for (const c of certs) {
        if (now < Date.parse(c.validFrom) || now > Date.parse(c.validTo)) return verdict('untrusted', 'CERT_NOT_VALID_NOW');
        if (revoked.has(c.serialNumber.toLowerCase().replace(/^0+/, ''))) return verdict('untrusted', 'CERT_REVOKED');
    }
    const top = certs[certs.length - 1];

    // 2. Evidence consistency (checked even for untrusted roots: a mismatch is proof of replay/splice).
    let kd;
    try {
        kd = parseKeyDescription(extension(certs[0]));
    } catch { return verdict('untrusted', 'NO_OR_BAD_KEY_DESCRIPTION'); }
    const want = Buffer.isBuffer(expect.challenge) ? expect.challenge : Buffer.from(expect.challenge);
    checks.challengeBound = kd.challenge.equals(want);
    const leafSpki = certs[0].publicKey.export({ type: 'spki', format: 'der' });
    checks.publicKeyMatches = leafSpki.equals(Buffer.from(expect.publicKeySpkiB64 ?? '', 'base64'));
    const evidence = {
        securityLevel: kd.attestationSecurityLevel, keymasterLevel: kd.keymasterSecurityLevel,
        packages: kd.auth.packages?.map(p => p.name) ?? [], signerDigests: kd.auth.signerDigests ?? [],
        verifiedBootState: kd.auth.verifiedBootState ?? null, deviceLocked: kd.auth.deviceLocked ?? null,
        origin: kd.auth.origin ?? null, osPatchLevel: kd.auth.osPatchLevel ?? null, chainLength: certs.length, checks,
    };
    if (!checks.challengeBound) return verdict('untrusted', 'CHALLENGE_MISMATCH', { evidence });
    if (!checks.publicKeyMatches) return verdict('untrusted', 'PUBLIC_KEY_MISMATCH', { evidence });

    // 3. Trust anchor: only Google's published roots make the claims authentic. Anything else proves nothing either way.
    const pinned = roots.map(p => new X509Certificate(p));
    checks.googleRoot = pinned.some(r => r.raw.equals(top.raw)) || pinned.some(r => top.checkIssued(r) && top.verify(r.publicKey));
    if (!checks.googleRoot) return verdict('inconclusive', 'UNRECOGNIZED_ROOT', { evidence });

    // 4. Claims, now authentic: genuine hardware key, generated on-device, for OUR app.
    if (kd.attestationSecurityLevel === 'Software') return verdict('inconclusive', 'SOFTWARE_ONLY_ATTESTATION', { evidence });
    if (kd.auth.origin !== undefined && kd.auth.origin !== 0) return verdict('untrusted', 'KEY_NOT_GENERATED_ON_DEVICE', { evidence });
    const pkgs = evidence.packages, digests = evidence.signerDigests;
    const ok = pkgs.length === 1 && expect.apps?.[pkgs[0]] && digests.length > 0 && digests.every(d => expect.apps[pkgs[0]].includes(d));
    checks.appAllowed = Boolean(ok);
    if (!ok) return verdict('untrusted', 'UNEXPECTED_APP_OR_SIGNER', { evidence });
    return verdict('trusted', 'OK', { evidence });
}

function extension(cert) {
    // Node has no extension API: locate the OID (06 0a 2b 06 01 04 01 d6 79 02 01 11) in the cert DER, then read OCTET STRING.
    const raw = cert.raw, oid = Buffer.from('060a2b06010401d679020111', 'hex');
    const at = raw.indexOf(oid);
    if (at < 0) throw new Error('no KeyDescription');
    let n = read(raw, at + oid.length);
    if (n.tag === 1) n = read(raw, n.end); // optional critical BOOLEAN
    return n.value; // OCTET STRING contents = KeyDescription SEQUENCE
}
