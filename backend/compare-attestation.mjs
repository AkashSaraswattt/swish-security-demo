// Side-by-side table of recorded attestation diagnostics (attest-evidence.jsonl): client claim vs verified evidence.
import { readFileSync } from 'node:fs';
const file = new URL('./attest-evidence.jsonl', import.meta.url);
const rows = readFileSync(file, 'utf8').trim().split('\n').filter(Boolean).map(l => JSON.parse(l));
console.log('time(UTC)  user  claimed-package            attested-package           level               boot        digest(8)  result / code');
for (const r of rows) {
    const e = r.evidence ?? {};
    console.log([r.at.slice(11, 19).padEnd(9), String(r.reported.androidUser).padEnd(4), (r.reported.package || '-').padEnd(26),
        (e.packages?.join(',') || '-').padEnd(26), (e.securityLevel || '-').padEnd(19), (e.verifiedBootState || '-').padEnd(11),
        (e.signerDigests?.[0]?.slice(0, 8) || '-').padEnd(10), `${r.result.toUpperCase()} / ${r.code}`].join(' '));
}
