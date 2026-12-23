// Writes docs/product/DECISIONS.md from the data in index.html, so the log has one source.
import {readFileSync, writeFileSync} from 'node:fs';
const dir = new URL('.', import.meta.url);
const html = readFileSync(new URL('index.html', dir), 'utf8');
const {decisions} = JSON.parse(html.match(/id="data">([\s\S]*?)<\/script>/)[1]);
const md = decisions.map(d => `## ${d.id}: ${d.title}

**Status:** ${d.status} · **Date:** ${d.date || '2026-12-22'}

**Context:** ${d.context}

${d.options.map(o => `- ${o[1] ? `**${o[0]}** (${d.status === 'Accepted' ? 'chosen' : 'recommended'})` : o[0]}: ${o[2]}`).join('\n')}

**Why:** ${d.why}
${d.evidence.length ? '\n**Evidence:** ' + d.evidence.map(x => `[${x[0]}](${x[1]})`).join(', ') + '\n' : ''}`).join('\n');
writeFileSync(new URL('../docs/product/DECISIONS.md', dir), `# Decision log\n\nGenerated from \`index.html\` by \`export-decisions.mjs\`. Edit the data there.\n\n${md}`);
console.log(`${decisions.length} decisions written`);
