const main = document.getElementById('main');
const live = document.getElementById('live');
let visit = 0; // goes up on every page change, so late answers for an old page are ignored

const CAUSES = {
  DB_POOL_EXHAUSTED: 'It ran out of database connections', DB_SLOW_QUERY: 'A database query is too slow', DB_DEADLOCK: 'Transactions block each other',
  DB_SCHEMA_MISMATCH: 'The database is missing a column', DB_CONNECTION_FAILED: 'The database refuses the app', MEMORY_LEAK: 'Memory keeps filling up',
  THREAD_POOL_EXHAUSTED: 'All web threads are busy', DOWNSTREAM_TIMEOUT: 'Another service is too slow', DOWNSTREAM_ERROR: 'Another service is failing',
  BAD_CONFIG: 'A setting is wrong', BAD_RESPONSE_FORMAT: 'A reply has an unexpected format', CODE_BUG: 'There is a bug in our code', DISK_FULL: 'The disk is full',
  TRAFFIC_SPIKE: 'Too many requests at once', NOT_SURE: 'Not sure',
};
const METRICS = [
  ['response_time_p95_ms', 'Response time', '95 of 100 requests were faster than this', '\u00a0ms'], ['error_rate_percent', 'Failed requests', 'Share of all requests', '%'],
  ['requests_per_second', 'Finished requests', 'Per second', '/s'], ['open_requests', 'Open requests', 'Started but not answered yet', ''], ['db_connections_active', 'Database connections in use', 'The dashed line is the maximum', '', 'db_connections_max'],
  ['db_connections_waiting', 'Waiting for a connection', 'Requests in the queue', ''], ['web_threads_busy', 'Busy web threads', 'The dashed line is the maximum', '', 'web_threads_max'],
  ['heap_used_mb', 'Memory in use', 'The dashed line is the maximum', '\u00a0MB', 'heap_max_mb'], ['cpu_percent', 'CPU', 'Of the two cores the app may use', '%'],
];

/** Builds an element. Text is always added as text, so data can never become HTML. */
function h(tag, props = {}, ...children) {
  const svg = ['svg', 'path', 'line', 'circle', 'text'].includes(tag);
  const el = svg ? document.createElementNS('http://www.w3.org/2000/svg', tag) : document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (value === undefined || value === null || value === false) continue;
    if (key.startsWith('on')) el.addEventListener(key.slice(2), value);
    else el.setAttribute(key, value === true ? '' : value);
  }
  el.append(...children.flat(3).filter(c => c !== null && c !== undefined && c !== false));
  return el;
}

async function api(path, body) {
  let response;
  try {
    response = await fetch('/api' + path, body === undefined ? {} : { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
  } catch {
    throw new Error('The server did not answer. Check your connection and try again.');
  }
  const data = await response.json().catch(() => null);
  if (!response.ok) throw Object.assign(new Error(data?.detail || 'Something went wrong on the server. Try again.'), { status: response.status });
  return data;
}

function show(title, ...content) {
  document.title = title ? `${title} | Faultline` : 'Faultline: find out why it broke';
  main.replaceChildren(...content.flat().filter(Boolean));
}

const average = values => values.length ? values.reduce((a, b) => a + b, 0) / values.length : 0;
const split = (points, start) => [points.filter(p => p[1] !== null && p[0] > 3 && p[0] <= start), points.filter(p => p[1] !== null && p[0] > start)];
const number = n => n >= 100 ? Math.round(n).toLocaleString('en-IN') : String(Math.round(n * 10) / 10);
const path = points => points.map((p, i) => `${i ? 'L' : 'M'}${p[0].toFixed(1)} ${p[1].toFixed(1)}`).join('');
const plain = text => (text ?? '').replace(/[`*]/g, ''); // some models add Markdown
const isRight = d => d.investigation?.report && d.investigation.report.cause === d.knownCause && (named(d.investigation.report) ?? null) === (d.knownChange ?? null);
const named = report => report.changeId && report.changeId.toUpperCase() !== 'NONE' ? report.changeId : null;

/* Home: every recording as one trace, lined up on the moment it broke */

async function home() {
  const me = visit;
  const rows = await api('/incidents');
  if (me !== visit) return;
  const traces = rows.map(trace).sort((a, b) => b.size - a.size);
  show('',
    h('div', { class: 'intro' },
      h('h1', {}, 'One shop, broken 20 times. Here is why.'),
      h('div', {}, h('p', {}, 'Faultline reads the logs, metrics and recent changes of a broken app. It names the likely cause and shows the exact lines that prove it.'),
        h('a', { class: 'button', href: '#/new' }, 'Try your own log'))),
    h('div', { class: 'drum play' },
      h('div', { class: 'drum-key', 'aria-hidden': 'true' }, h('span', {}, 'What people noticed'), h('span', { class: 'when' }, h('span', {}, 'Working'), h('span', {}, 'Broken')), h('span', {}, 'What Faultline found')),
      h('ol', {}, traces.map(t => t.row))));
}

function trace(r) {
  const [before, after] = split(r.errorRate, r.startsAtSecond), [quick, slow] = split(r.responseTime, r.startsAtSecond);
  const errors = average(after.map(p => p[1])), was = average(quick.map(p => p[1])), now = average(slow.map(p => p[1]));
  const useErrors = errors > 5 || now < was * 1.3;
  const [calm, shake] = useErrors ? [before, after] : [quick, slow];
  const top = useErrors ? Math.max(12, ...shake.map(p => p[1])) : Math.max(...shake.map(p => p[1]));
  const at = p => [200 + (p[0] - r.startsAtSecond) * (p[0] <= r.startsAtSecond ? 200 / Math.max(1, r.startsAtSecond - 3) : 400 / 42), 48 - p[1] / top * 41];
  const left = calm.map(at), right = shake.map(at), joint = [200, left.length ? left.at(-1)[1] : 48];
  const label = useErrors ? `${number(errors)}% of requests failed` : `Response time: ${(was / 1000).toFixed(1)} s, then ${(now / 1000).toFixed(1)} s`;
  const row = h('li', {}, h('a', { class: 'row', href: '#/incident/' + r.id },
    h('strong', {}, r.title),
    h('svg', { viewBox: '0 0 600 54', preserveAspectRatio: 'none', role: 'img', 'aria-label': label },
      h('path', { class: 'crack', d: 'M200 0L207 13L194 27L206 41L200 54' }), h('path', { class: 'calm', d: path([...left, joint]) }), h('path', { class: 'shake', pathLength: 1, d: path([joint, ...right]) })),
    h('span', { class: 'result' }, r.cause ? CAUSES[r.cause] : 'Not investigated yet', h('small', {}, label, r.right === false && '. Faultline got this one wrong.'))));
  return { row, size: useErrors ? 100 + errors : now / was };
}

/* One incident */

async function incident(id, running) {
  const me = visit;
  const d = await api('/incidents/' + encodeURIComponent(id));
  if (me !== visit) return;
  const i = d.incident, v = d.investigation;
  const slot = h('div', {});
  const again = h('button', { class: 'button quiet', type: 'button', onclick: () => start(i.id, slot, again) }, v ? 'Investigate again' : 'Investigate');
  const hasMetrics = Object.keys(i.metrics).length > 0;
  show(i.title,
    h('a', { class: 'back', href: '#/' }, 'All incidents'),
    h('div', { class: 'head' }, h('div', {}, h('h1', {}, i.title), h('p', {}, i.symptom)), h('div', {}, again)),
    slot,
    hasMetrics && h('section', {}, h('h2', {}, 'What the app measured'), h('p', { class: 'soft' }, i.fromVisitor ? '' : 'The problem starts at the pink line. Point at a chart to read a value.'),
      h('div', { class: 'charts' }, METRICS.filter(m => i.metrics[m[0]]).map(m => chart(m, i)))),
    i.changes.length > 0 && h('section', {}, h('h2', {}, 'What changed before it'), h('p', { class: 'soft' }, i.fromVisitor ? '' : 'Most of these are harmless, as in real life.'),
      h('div', { class: 'changes' }, i.changes.map(c => h('article', { class: 'change', id: 'change-' + c.id, tabindex: '-1' }, h('h3', {}, c.title), h('p', { class: 'soft' }, c.author ? `${c.id} by ${c.author}` : c.id),
        h('pre', { class: 'diff', tabindex: '0', role: 'region', 'aria-label': 'Changed lines of ' + c.id }, c.diff.split('\n').map(l => h('span', { class: l.startsWith('+') ? 'add' : l.startsWith('-') ? 'del' : null }, l || ' '))))))),
    h('section', {}, h('h2', {}, 'The log'), h('p', { class: 'soft' }, `${i.log.length} lines${i.fromVisitor ? '. This incident is deleted after a day. Only people with this link can open it.' : ', shortened: repeats of the same line are left out.'}`),
      h('div', { class: 'log', tabindex: '0', role: 'region', 'aria-label': 'Log' }, i.log.map((l, n) => h('div', { id: 'line-' + n, class: /\b(ERROR|WARN)\b/.exec(l.slice(0, 60))?.[1] }, l || ' ')))));
  if (v?.status === 'RUNNING') follow(v.id, i.id, slot, again);
  else slot.replaceChildren(...result(d, slot, again));
  if (running === 'start') start(i.id, slot, again);
}

function result(d, slot, again) {
  const v = d.investigation, i = d.incident;
  const retry = text => h('button', { class: 'button', type: 'button', onclick: () => start(i.id, slot, again) }, text);
  if (!v) return [h('div', { class: 'note idle' }, h('h2', {}, 'Nobody has looked into this yet'), h('p', {}, 'Faultline can read the data below and look for the cause.'), retry('Investigate'))];
  if (v.status === 'FAILED') return [h('div', { class: 'note' }, h('h2', {}, 'The investigation did not finish'), h('p', {}, v.problem), retry('Try again')), steps(v)];
  const r = v.report, bad = v.status === 'REJECTED', change = named(r), quotes = r.evidence ?? [];
  if (change) document.getElementById('change-' + change)?.classList.add('blamed');
  return [
    h('div', { class: 'report' + (bad ? ' bad' : '') },
      h('div', {}, h('h2', { class: 'cause' }, CAUSES[r.cause]), bad && h('p', {}, 'Do not trust this answer. Some of its proof does not exist in the data.'), h('p', {}, plain(r.explanation)),
        r.fix && [h('h3', {}, 'What to do first'), h('p', {}, plain(r.fix))],
        d.knownCause && h('p', { class: 'known' }, h('b', { 'aria-hidden': 'true' }, isRight(d) ? '✓' : '✕'), isRight(d) ? 'Correct. This is how the shop was broken.'
          : `Wrong. The real cause: ${CAUSES[d.knownCause].toLowerCase()}, ${d.knownChange ? 'because of ' + d.knownChange : 'and no change did it'}.`)),
      h('div', {}, h('h3', {}, quotes.length ? 'The proof' : 'No proof was given'), quotes.length > 0 && h('p', { class: 'muted' }, 'Select a line to see it in the data.'),
        h('ul', { class: 'proof' }, quotes.map(e => h('li', {}, proof(e, i, change)))))),
    steps(v)];
}

function proof(e, i, change) {
  const tidy = t => (t ?? '').replace(/\s+/g, ' ').trim(), quote = tidy(e.quote);
  const inChange = c => tidy(`${c.id} ${c.title}\n${c.diff}`).includes(quote);
  const line = i.log.findIndex(l => tidy(l).includes(quote) || tidy(l).length > 20 && quote.startsWith(tidy(l)));
  const c = i.changes.find(c => c.id === change && inChange(c)) ?? i.changes.find(inChange);
  const m = METRICS.find(m => i.metrics[m[0]] && (quote.includes(m[0]) || m[4] && quote.includes(m[4])));
  const [target, where] = quote.length < 12 ? [null, 'Too short to prove anything'] : line >= 0 ? ['line-' + line, `Log line ${line + 1}`] : c ? ['change-' + c.id, 'Change ' + c.id]
    : m ? ['chart-' + m[0], 'Chart: ' + m[1].toLowerCase()] : [null, 'This is not in the data'];
  const text = [h('mark', {}, e.quote), h('small', {}, plain(e.proves), ' ', target ? h('u', {}, where) : where + '.')];
  return target ? h('button', { type: 'button', onclick: () => point(target) }, text) : h('div', {}, text);
}

function point(id) {
  document.querySelectorAll('.found').forEach(e => e.classList.remove('found'));
  const el = document.getElementById(id), log = el.closest('.log');
  el.classList.add('found');
  if (log) { log.scrollTop = el.offsetTop - log.offsetTop - log.clientHeight / 2; log.scrollLeft = 0; }
  const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
  (log ?? el).scrollIntoView({ behavior: calm ? 'auto' : 'smooth', block: 'center' });
  (log ?? el).focus({ preventScroll: true });
}

function steps(v) {
  if (!v.steps.length) return null;
  return h('section', {}, h('h2', {}, 'How it got there'), h('ol', { class: 'steps' }, v.steps.map(step)),
    h('p', { class: 'soft' }, `Answered by ${v.model} on ${new Date(v.createdAt).toLocaleDateString('en-IN', { day: 'numeric', month: 'long', year: 'numeric' })}.`));
}

function step(s) {
  const names = { getMetrics: 'Compared the metrics', getRecentChanges: 'Read the recent changes' }, search = /^searchLogs\("(.*)"\)$/.exec(s.title);
  const title = search ? `Searched the log for “${search[1]}”` : names[s.title.replace('()', '')] ?? s.title;
  let detail = s.detail;
  if (s.kind === 'ANSWER') { try { const r = JSON.parse(detail); detail = `${CAUSES[r.cause] ?? r.cause}\n${r.explanation}`; } catch { /* shown as it is */ } }
  return h('li', { class: 'step' }, h('time', {}, `${Math.round(s.atMillis / 1000)} s`), detail ? h('details', {}, h('summary', {}, title), h('pre', { tabindex: '0', role: 'region', 'aria-label': title }, detail)) : h('span', {}, title));
}

async function start(id, slot, button) {
  button.disabled = true;
  try {
    const { id: run } = await api(`/incidents/${encodeURIComponent(id)}/investigations`, {});
    follow(run, id, slot, button);
  } catch (e) {
    button.disabled = false;
    slot.prepend(h('div', { class: 'note', role: 'alert' }, h('p', {}, e.message)));
    if (slot.children[1]?.getAttribute('role') === 'alert') slot.children[1].remove();
  }
}

async function follow(run, id, slot, button) {
  const me = visit;
  button.disabled = true;
  document.querySelectorAll('.found, .blamed').forEach(e => e.classList.remove('found', 'blamed'));
  const list = h('ol', { class: 'steps' }), clock = h('span', { class: 'soft' });
  slot.replaceChildren(h('div', { class: 'note idle' }, h('h2', {}, h('svg', { class: 'working', viewBox: '0 0 110 24', 'aria-hidden': 'true' }, h('path', { pathLength: 1, d: 'M2 12H40L46 3L54 22L60 6L66 12H108' })), 'Investigating'), clock, list));
  live.textContent = 'The investigation started.';
  let misses = 0;
  while (me === visit) {
    try {
      const v = await api('/investigations/' + run);
      if (me !== visit) return;
      misses = 0;
      v.steps.slice(list.children.length).forEach(s => { const li = step(s); list.append(li); live.textContent = li.lastChild.textContent.slice(0, 80); });
      clock.textContent = `${Math.max(0, Math.round((Date.now() - new Date(v.createdAt)) / 1000))} seconds. ${v.steps.length ? '' : 'The AI is deciding what to look at. '}You can leave this page and come back.`;
      if (v.status !== 'RUNNING') {
        const d = await api('/incidents/' + encodeURIComponent(id));
        if (me !== visit) return;
        slot.replaceChildren(...result(d, slot, button).filter(Boolean));
        live.textContent = 'The investigation is finished.';
        button.disabled = false;
        button.textContent = 'Investigate again';
        return;
      }
    } catch (e) {
      if (++misses > 5) {
        slot.replaceChildren(h('div', { class: 'note', role: 'alert' }, h('p', {}, e.message)));
        button.disabled = false;
        return;
      }
    }
    await new Promise(r => setTimeout(r, 1200));
  }
}

function chart([key, title, about, unit, limitKey], i) {
  const W = 320, H = 150, L = 38, R = 8, T = 8, B = 22, start = i.startsAtSecond ?? 0;
  const points = i.metrics[key].filter(p => p[1] !== null), limit = limitKey && i.metrics[limitKey]?.filter(p => p[1] !== null);
  const highest = Math.max(1, ...points.map(p => p[1]), ...(limit ?? []).map(p => p[1])), size = 10 ** Math.floor(Math.log10(highest));
  const top = key.endsWith('percent') && highest > 50 ? 100 : [1, 2, 4, 5, 10].map(n => n * size).find(n => n >= highest), end = Math.max(...i.metrics[key].map(p => p[0]));
  const x = s => L + s / end * (W - L - R), y = n => T + (1 - n / top) * (H - T - B), at = p => [x(p[0]), y(p[1])];
  const calm = points.filter(p => p[0] <= start), shake = points.filter(p => p[0] > start);
  const line = h('line', { class: 'grid', y1: T, y2: H - B, visibility: 'hidden' }), dot = h('circle', { r: 4.5, visibility: 'hidden' }), tip = h('div', { class: 'tip', hidden: true });
  const [b, a] = split(i.metrics[key], start).map(ps => ps.length ? number(average(ps.map(p => p[1]))) + unit : 'no data');
  const move = e => {
    const box = svg.getBoundingClientRect(), s = ((e.clientX - box.left) / box.width * W - L) / (W - L - R) * end;
    const p = points.reduce((best, q) => Math.abs(q[0] - s) < Math.abs(best[0] - s) ? q : best, points[0]);
    if (!p) return;
    const [px, py] = at(p);
    for (const [el, props] of [[line, { x1: px, x2: px }], [dot, { cx: px, cy: py, fill: p[0] > start ? 'var(--rupture)' : 'var(--trace)' }]]) { for (const k in props) el.setAttribute(k, props[k]); el.setAttribute('visibility', 'visible'); }
    tip.hidden = false;
    tip.textContent = `${number(p[1])}${unit} at ${p[0]} s`;
    tip.style.left = Math.min(82, Math.max(18, px / W * 100)) + '%';
  };
  const leave = () => { tip.hidden = true; line.setAttribute('visibility', 'hidden'); dot.setAttribute('visibility', 'hidden'); };
  const label = (tx, ty, anchor, text) => h('text', { x: tx, y: ty, 'text-anchor': anchor }, text);
  const svg = h('svg', { viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': `${title}: average ${b} before, ${a} after`, onpointermove: move, onpointerdown: move, onpointerleave: leave },
    [0, top / 2, top].map(n => [h('line', { class: 'grid', x1: L, x2: W - R, y1: y(n), y2: y(n) }), label(L - 6, y(n) + 4, 'end', number(n))]),
    label(L, H - 5, 'start', '0 s'), i.startsAtSecond && [h('line', { class: 'break', x1: x(start), x2: x(start), y1: T, y2: H - B }), label(x(start), H - 5, 'middle', 'breaks')], label(W - R, H - 5, 'end', end + ' s'), line,
    limit && h('path', { class: 'limit', d: path(limit.filter(p => p[0] <= start).map(at)) + path(limit.filter(p => p[0] > start).map(at)) }), h('path', { class: 'calm', d: path(calm.map(at)) }), h('path', { class: 'shake', d: path(shake.map(at)) }), dot);
  return h('div', { class: 'chart', id: 'chart-' + key, tabindex: '-1' }, h('h3', {}, `${title}: ${b}, then ${a}`), h('p', {}, about), svg, tip);
}

/* How it works */

async function how() {
  const me = visit;
  const [score, past, rows] = await Promise.all([api('/evaluation').catch(() => null), api('/past-incidents'), api('/incidents')]);
  if (me !== visit) return;
  const titles = Object.fromEntries(rows.map(r => [r.id, r.title])), group = used => score.outcomes.filter(o => o.usedPast === used), right = list => list.filter(o => o.right).length;
  const cell = o => h('td', {}, h('span', { class: o.right ? 'yes' : 'no' }, o.right ? '✓ Right' : o.causeRight ? '✕ Right cause, wrong change' : o.status === 'FAILED' ? '✕ No answer' : '✕ ' + CAUSES[o.answered]));
  show('How it works',
    h('div', { class: 'page-head' }, h('h1', {}, 'How it works'), h('p', {}, 'An AI is good at reading messy logs, but it can also invent things. So the AI does the reading, and plain Java code checks what it says.')),
    h('ol', { class: 'stages' },
      [['It looks around', 'The AI gets three tools: search the log, compare the metrics, and list recent changes. It can only read, and only this incident.'],
        ['It remembers', 'A similarity search in PostgreSQL finds three past incidents with the same symptoms. They are hints, not proof.'],
        ['It answers', 'The AI must fill in a fixed form: the cause, the change to blame, the proof and the first fix. It may say it is not sure.'],
        ['Java checks it', 'Every quote is looked up in the real data. If one was invented, the AI gets one more try. After that the answer is marked as not trusted.']].map(([t, p]) => h('li', {}, h('h2', {}, t), h('p', {}, p)))),
    score && h('section', {}, h('h2', {}, 'How often it is right'), h('p', {}, 'I broke the shop myself, so every real cause is known. An answer only counts as right if both the cause and the change to blame are right.'),
      h('div', { class: 'scores' }, [[false, 'Without past incidents'], [true, 'With past incidents']].map(([used, name]) => h('p', {}, h('strong', {}, `${right(group(used))} of ${group(used).length}`), name))),
      right(group(true)) === right(group(false)) && h('p', {}, 'In this test, past incidents made no difference to the total.'),
      h('p', { class: 'soft' }, `Measured on ${new Date(score.measuredOn).toLocaleDateString('en-IN', { day: 'numeric', month: 'long', year: 'numeric' })} with ${score.model}. One run on 20 incidents is a small test, so small differences can be luck.`),
      h('div', { class: 'table', tabindex: '0', role: 'region', 'aria-label': 'Results for each incident' }, h('table', {}, h('thead', {}, h('tr', {}, ['Incident', 'Real cause', 'Without past incidents', 'With past incidents'].map(t => h('th', { scope: 'col' }, t)))),
        h('tbody', {}, group(true).map(o => h('tr', {}, h('td', {}, h('a', { href: '#/incident/' + o.incidentId }, titles[o.incidentId] ?? o.incidentId)), h('td', {}, CAUSES[o.expected]), cell(group(false).find(q => q.incidentId === o.incidentId)), cell(o))))))),
    h('section', {}, h('h2', {}, 'The past incidents it learns from'), h('p', {}, `${past.length} short notes about problems in other made-up systems. None of them is about the shop.`),
      h('ul', { class: 'notes' }, past.map(p => h('li', {}, h('details', {}, h('summary', {}, p.title), h('p', {}, p.symptoms), h('p', {}, h('b', {}, 'Fix: '), p.fix)))))));
}

/* A visitor's own incident */

function add() {
  const field = (name, label, hint, input) => h('div', {}, h('label', { for: name }, label), hint && h('span', { class: 'hint', id: name + '-hint' }, hint), input);
  const text = (id, max, props = {}) => h('input', { id, maxlength: max, required: true, autocomplete: 'off', ...props });
  const area = (id, rows, max, props = {}) => h('textarea', { id, rows, maxlength: max, spellcheck: 'false', ...props });
  const title = text('title', 120), symptom = text('symptom', 500), log = area('log', 12, 60000, { required: true, 'aria-describedby': 'log-hint' }), changeTitle = text('change-title', 120, { required: false }), diff = area('diff', 5, 3000);
  const problem = h('p', { class: 'error', role: 'alert' }), send = h('button', { class: 'button' }, 'Investigate');
  const example = h('button', { class: 'button quiet', type: 'button', onclick: () => {
    title.value = 'Password reset emails are not sent';
    symptom.value = 'People ask for a reset link, but nothing arrives.';
    log.value = ['09:14:02 INFO  ResetService - Reset requested for user 8841', '09:14:02 ERROR MailClient - Could not send mail for user 8841', 'org.springframework.mail.MailAuthenticationException: Authentication failed',
      '\tat com.acme.mail.MailClient.send(MailClient.java:41)', 'Caused by: jakarta.mail.AuthenticationFailedException: 535 5.7.8 Username and password not accepted', '09:14:40 INFO  LoginService - User 1202 logged in',
      '09:15:11 INFO  ResetService - Reset requested for user 317', '09:15:12 ERROR MailClient - Could not send mail for user 317', 'org.springframework.mail.MailAuthenticationException: Authentication failed'].join('\n');
    changeTitle.value = 'Move mail settings to the new config file';
    diff.value = '- spring.mail.username=${MAIL_USER}\n+ spring.mail.username=${MAIL_USERNAME}';
  } }, 'Fill in an example');
  const form = h('form', { onsubmit: async e => {
    e.preventDefault();
    problem.textContent = '';
    if (!changeTitle.value.trim() !== !diff.value.trim()) { problem.textContent = 'Fill in both the name and the changed lines, or leave both empty.'; return; }
    send.disabled = true;
    try {
      const { id } = await api('/incidents', { title: title.value, symptom: symptom.value, log: log.value, changes: diff.value.trim() ? [{ title: changeTitle.value, diff: diff.value }] : [] });
      startNext = id;
      location.hash = '#/incident/' + id;
    } catch (e) {
      problem.textContent = e.message;
      send.disabled = false;
    }
  } },
    field('title', 'What is the problem?', null, title), field('symptom', 'What do people see?', null, symptom),
    field('log', 'Log', 'Up to 60,000 characters. Do not paste real customer data. Emails, passwords and keys are hidden before saving, but this cannot catch everything. The text is sent to the AI service.', log),
    h('fieldset', {}, h('legend', {}, 'A recent change (optional)'), field('change-title', 'Name of the change', null, changeTitle), field('diff', 'Changed lines', null, diff)),
    problem, h('div', { class: 'buttons' }, send, example));
  show('Try your own log', h('div', { class: 'page-head' }, h('h1', {}, 'Try your own log'), h('p', {}, 'Paste the log of something that broke. It is deleted after a day, and only people with your link can open it.')), form);
}

let startNext = null;

async function route(first) {
  visit++;
  const me = visit, [page, id] = location.hash.replace(/^#\/?/, '').split('/').map(decodeURIComponent);
  for (const a of document.querySelectorAll('nav a')) a.toggleAttribute('aria-current', a.hash === '#/' + (page === 'incident' ? '' : page));
  document.querySelectorAll('nav a[aria-current]').forEach(a => a.setAttribute('aria-current', 'page'));
  scrollTo(0, 0);
  if (!first) main.focus({ preventScroll: true });
  try {
    if (page === 'incident' && id) { const go = startNext === id && 'start'; startNext = null; await incident(id, go); }
    else if (page === 'how') await how();
    else if (page === 'new') add();
    else await home();
  } catch (e) {
    if (me === visit) show('Problem', h('div', { class: 'page-head' }, h('h1', {}, e.status === 404 ? 'This incident is gone' : 'This page did not load'), h('p', {}, e.message), h('p', {}, h('a', { class: 'button', href: '#/' }, 'See all incidents'))));
  }
}
addEventListener('hashchange', () => { if (/^#(\/|$)/.test(location.hash) || !location.hash) route(false); });
route(true);
