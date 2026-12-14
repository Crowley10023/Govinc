#!/usr/bin/env node
'use strict';
/*
 * Deterministic mock AI provider for the Govinc AI flows (Node built-ins only, no dependencies).
 *
 *   node e2e/support/mock-ai-server.js            # port from MOCK_AI_PORT (default 9101)
 *
 * Provider endpoints (what com.govinc.util.OpenAIUtil calls):
 *   POST /v1/chat/completions   OpenAI / "OpenAI custom" (base URL http://127.0.0.1:9101/v1)
 *   POST /api/chat              Ollama (base URL http://127.0.0.1:9101), "stream": false and NDJSON streaming
 *   POST /api/generate          Ollama generate
 *   GET  /api/tags, /v1/models  model lists (connection tests)
 *   POST /v1/messages           Anthropic Messages API (also with the web_search server tool)
 *   POST /v1/responses          OpenAI Responses API with the web_search tool (CR-008 "Check internet")
 *
 * Control endpoints (for tests):
 *   GET  /__mock/health         {ok:true}
 *   GET  /__mock/log            every received request {n, method, url, kind, prompt, ...}
 *   POST /__mock/reset          clears the log and resets the mode to "ok"
 *   POST /__mock/mode           {"mode":"ok|http500|invalid-json|empty|timeout|slow", "delayMs":N}
 *                               "timeout" never answers (until the client gives up), "slow" answers after delayMs.
 *
 * The reply is chosen by inspecting the prompt (see classify()); everything is deterministic.
 */
const http = require('http');

const PORT = Number(process.env.MOCK_AI_PORT || 9101);
const state = { mode: 'ok', delayMs: 0, log: [], seq: 0 };

const LANG_CODE = { german: 'de', english: 'en', french: 'fr', spanish: 'es', czech: 'cs', italian: 'it', portuguese: 'pt', dutch: 'nl', japanese: 'ja', chinese: 'zh' };

function readBody(req) {
  return new Promise((resolve) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
  });
}

function send(res, status, body, type = 'application/json') {
  const text = typeof body === 'string' ? body : JSON.stringify(body);
  res.writeHead(status, { 'Content-Type': type + '; charset=utf-8', 'Content-Length': Buffer.byteLength(text) });
  res.end(text);
}

function lastUserPrompt(payload) {
  if (!payload) return '';
  if (typeof payload.prompt === 'string') return payload.prompt;
  const msgs = Array.isArray(payload.messages) ? payload.messages : [];
  for (let i = msgs.length - 1; i >= 0; i--) {
    const c = msgs[i].content;
    if (typeof c === 'string') return c;
    if (Array.isArray(c)) return c.map((p) => p.text || '').join('\n');
  }
  return '';
}

function guessLanguage(text) {
  const t = ` ${String(text).toLowerCase()} `;
  const score = (words) => words.reduce((n, w) => n + (t.includes(` ${w} `) ? 1 : 0), 0);
  const de = score(['der', 'die', 'das', 'und', 'ist', 'nicht', 'für', 'mit', 'werden', 'sind', 'zugriff', 'passwort']);
  const fr = score(['le', 'la', 'les', 'et', 'est', 'des', 'pour', 'avec', 'sont', 'une', 'un', 'mot', 'accès']);
  if (de > fr && de >= 2) return { code: 'de', name: 'German', confidence: 0.97 };
  if (fr > de && fr >= 2) return { code: 'fr', name: 'French', confidence: 0.96 };
  return { code: 'en', name: 'English', confidence: 0.99 };
}

function matchAll(re, text) {
  const out = [];
  let m;
  while ((m = re.exec(text)) !== null) out.push(m);
  return out;
}

const THEME = {
  primaryColor: '#1f5fbf', primaryColorDark: '#17458c', accentColor: '#e8890c', backgroundColor: '#f6f8fc', borderColor: '#d3dbe8',
  navViolet: '#2b3a67', textMain: '#1d2433', shineGlare: '#ffffff', shineHighlight: '#dbe7ff', secondaryColor: '#5b6b8a',
  fontFamily: 'Segoe UI, Arial, sans-serif', fontSizeNav: '1em', fontSizeHeadline: '1.5em',
  successGreen: '#1e8e3e', errorRed: '#c5221f',
  modalBeige1: '#fbf8f1', modalBeige2: '#f3ede0', modalBeige3: '#e9dfc9', modalBeige4: '#ddd0b3',
  labelGold: '#b7791f', gray777: '#777777', gray888: '#888888',
  tableBg1: '#ffffff', tableBg2: '#f4f7fb', tableBg3: '#e9eff8', tableBg4: '#dde6f4', tableBg5: '#cfdcf0',
  headerGradHighlight: '#3b78d8', yellowHighlight: '#fff3b0', tableHover1: '#e3ecfa', tableHover2: '#d3e1f7',
  alertBg1: '#fdecea', alertBg2: '#fff4e5', alertColor: '#8a1c17', takenOverBg: '#e6f4ea', dropdownBgHover: '#eef3fb',
  'org-name-color': '#2b3a67', 'org-name-font-size': '1.1em', 'tool-name-color': '#1f5fbf', 'tool-name-font-size': '1.2em',
  fontSizeBody: '1em', fontSizeBtn: '0.95em', spacingBase: '8px',
};

/** Controls of an update prompt (CR-008): id, current answer id, current comment and the document findings. */
function updateControls(p) {
  const part = p.split('SECURITY CONTROLS:\n')[1] || '';
  return part.split(/^(?=- id=\d+ \|)/m).filter((b) => /^- id=\d+ \|/.test(b)).map((b) => ({
    id: Number(b.match(/^- id=(\d+)/)[1]),
    answer: (b.match(/CURRENT ANSWER: id=(\d+)/) || [])[1] ? Number(b.match(/CURRENT ANSWER: id=(\d+)/)[1]) : null,
    comment: (b.match(/<<<COMMENT\n([\s\S]*?)\n\s*COMMENT>>>/) || [])[1] || '',
    findings: matchAll(/\* Document \d+: answerId=(\d+) \([^)]*\), confidence ([\d.]+)/g, b).map((m) => ({ answerId: Number(m[1]), confidence: Number(m[2]) })),
  }));
}

/**
 * Compile stage of an update run (documents) and the answer of the web search tool (internet). Deterministic:
 * documents: the first answered finding becomes the new answer with its confidence, the comment gets one mock sentence;
 * internet: every second control gets the top answer, a mock URL (cited) and a sentence with that URL, the others are "not found".
 */
function updateReply(p) {
  const web = /is being UPDATED with PUBLIC information/.test(p);
  const controls = updateControls(p);
  const answerBlock = (p.split('MATURITY ANSWERS')[1] || '').split('SECURITY CONTROLS:')[0];
  const answers = matchAll(/^\s*- id=(\d+) \| rating=(\d+)/gm, answerBlock).map((m) => ({ id: Number(m[1]), rating: Number(m[2]) })).sort((a, b) => a.rating - b.rating);
  const top = answers[answers.length - 1] || {};
  const citations = [];
  const reply = controls.map((c, i) => {
    if (web) {
      if (i % 2 !== 0) return { controlId: c.id, answerId: null, confidence: 0, conflict: false, comment: c.comment, logNote: 'not found', shortenedReason: '', sources: [] };
      const url = `https://mock.example/security/${c.id}`;
      citations.push(url);
      const sentence = ` Public mock statement (source: ${url}).`;
      const comment = c.comment.includes(url) ? c.comment : (c.comment + sentence).trim();
      return { controlId: c.id, answerId: top.id && top.id !== c.answer ? top.id : null, confidence: 0.9, conflict: false, comment, logNote: `Mock public note for control ${c.id}.`, shortenedReason: '', sources: [url] };
    }
    const finding = c.findings[0];
    if (!finding) return { controlId: c.id, answerId: null, confidence: 0, conflict: false, logNote: 'nothing new', shortenedReason: '', sources: [] };
    const sentence = '[Mock] Documents confirm this control.';
    const comment = c.comment.includes(sentence) ? c.comment : (c.comment + ' ' + sentence).trim();
    return { controlId: c.id, answerId: finding.answerId, confidence: finding.confidence, conflict: false, comment, logNote: `Mock log note for control ${c.id}.`, shortenedReason: '', sources: [] };
  });
  return { kind: web ? 'web-update' : 'update-compile', reply: JSON.stringify(reply), citations };
}

/** Returns {kind, reply} for a prompt; reply is the assistant text. */
function classify(prompt) {
  const p = String(prompt);

  if (/Detect the primary language of the following text/i.test(p)) {
    const text = p.split('Text to analyze:')[1] ? p.split('Text to analyze:')[1].split('Return format')[0] : p;
    const l = guessLanguage(text);
    return { kind: 'language-detect', reply: JSON.stringify({ detectedLanguage: l.code, languageName: l.name, confidence: l.confidence }) };
  }

  // CR-008 point 5: content translation (batch of catalog texts with a structured JSON answer) and the translation of one comment
  if (/Translate each text below from/i.test(p) && /Texts \(JSON\):/.test(p)) {
    const target = (p.match(/ to (\w+)\.\n/) || [])[1] || 'English';
    const code = LANG_CODE[target.toLowerCase()] || target.toLowerCase();
    let texts = [];
    try { texts = JSON.parse(p.split('Texts (JSON):')[1].trim()); } catch { texts = []; }
    return { kind: 'translate-batch', reply: JSON.stringify({ translations: texts.map((t) => ({ id: t.id, text: `[${code}] ${t.text}` })) }) };
  }

  if (/Translate the following comment from an assessment/i.test(p) && /Comment \(JSON string\):/.test(p)) {
    const target = (p.match(/ to (\w+)\.\n/) || [])[1] || 'English';
    const code = LANG_CODE[target.toLowerCase()] || target.toLowerCase();
    let comment = '';
    try { comment = JSON.parse(p.split('Comment (JSON string):')[1].trim()); } catch { comment = ''; }
    return { kind: 'translate-comment', reply: JSON.stringify({ translation: `[${code}] ${comment}` }) };
  }

  const tr = p.match(/Translate the following security control information to (\w+)/i);
  if (tr) {
    const code = LANG_CODE[tr[1].toLowerCase()] || tr[1].toLowerCase();
    const field = (label) => {
      const m = p.match(new RegExp('^' + label + ': (.*)$', 'm'));
      return m ? `[${code}] ${m[1].trim()}` : '';
    };
    return { kind: 'translate', reply: JSON.stringify({ name: field('Name'), detail: field('Detail'), domain: field('Domain') }) };
  }

  if (/Determine if the following control to be imported/i.test(p)) {
    const imported = (p.match(/=== CONTROL TO BE IMPORTED ===\s*\nName: (.*)/) || [])[1] || '';
    const norm = (s) => s.toLowerCase().replace(/^\[\w+\]\s*/, '').replace(/[^a-z0-9 ]/g, ' ').replace(/\s+/g, ' ').trim();
    const existing = matchAll(/ID: (\d+) \| Name: ([^|\n]*)/g, p).map((m) => ({ id: m[1], name: m[2].trim() }));
    const hit = existing.find((e) => norm(e.name) === norm(imported))
      || existing.find((e) => norm(imported) && (norm(e.name).includes(norm(imported)) || norm(imported).includes(norm(e.name))));
    const reply = hit
      ? `MATCHES: ${hit.id}\nPRIMARY_MATCH: ${hit.id}\nCONFIDENCE: HIGH\nREASONING: "${imported}" has the same objective as existing control "${hit.name}" (mock analysis).`
      : 'MATCHES: NONE\nPRIMARY_MATCH: NONE\nCONFIDENCE: LOW\nREASONING: No existing control covers the same objective (mock analysis).';
    return { kind: 'similarity', reply };
  }

  if (/generate exactly 5 yes\/no questions/i.test(p)) {
    const name = (p.match(/Security Control: (.*)/) || [])[1] || 'the control';
    return {
      kind: 'guide-questions',
      reply: JSON.stringify([1, 2, 3, 4, 5].map((i) => `Mock question ${i}: is ${name.trim()} documented, implemented and reviewed (aspect ${i})?`)),
    };
  }

  if (/determine which maturity level best fits/i.test(p)) {
    const answers = matchAll(/^- (.+?) \(Rating: (\d+)%/gm, p).map((m) => ({ text: m[1].trim(), rating: Number(m[2]) }));
    const yes = Number((p.match(/Yes percentage: (\d+)%/) || [])[1] || 0);
    let best = answers[0];
    answers.forEach((a) => { if (best && Math.abs(a.rating - yes) < Math.abs(best.rating - yes)) best = a; });
    return { kind: 'guide-propose', reply: best ? best.text : 'unknown' };
  }

  if (/write a concise 2-3 sentence summary of the current state/i.test(p)) {
    const name = (p.match(/security control "([^"]*)"/) || [])[1] || 'the control';
    const rating = (p.match(/proposed maturity rating is: ([^.\n]*)/) || [])[1] || 'n/a';
    return { kind: 'guide-summary', reply: `Mock AI summary for ${name}: the answers indicate a state matching "${rating.trim()}". Documentation and review cycles should be confirmed.` };
  }

  if (/Determine the optimal order to assess/i.test(p)) {
    const idx = matchAll(/^(\d+): /gm, p).map((m) => Number(m[1]));
    return { kind: 'wizard-order', reply: JSON.stringify(idx.slice().reverse()) };
  }

  if (/estimate the most likely maturity level/i.test(p)) {
    const answers = matchAll(/^- (.+?) \(Rating: (\d+)%/gm, p).map((m) => m[1].trim());
    const pick = answers[Math.floor(answers.length / 2)] || '';
    return { kind: 'wizard-guess', reply: JSON.stringify({ answer: pick, confidence: 72, reasoning: 'Mock estimate: typical organisations reach the middle level.' }) };
  }

  if (/e-mail/i.test(p) && /Return ONLY a JSON object with two keys: "subject" and "body"/.test(p)) {
    const lang = (p.match(/in (\w+), the sender's language/) || [])[1] || 'English';
    const anchor = (p.match(/<a href="[^"]*">[^<]*<\/a>/) || [''])[0];
    const sender = (p.match(/Sender name: (.*)/) || [])[1] || '';
    const subject = `[${lang}] Mock e-mail draft`;
    const body = `<p>[${lang}] Mock salutation,</p><p>This draft was written in ${lang} by the mock AI. ${anchor}</p><p>[${lang}] Regards${sender ? ', ' + sender.trim() : ''}</p>`;
    return { kind: 'email-draft', reply: JSON.stringify({ subject, body }) };
  }

  // CR-007 point 3: the instruction is the catalog prompt (or the built-in one), the output rules are fixed
  if (/Return the response as HTML using only <p>, <strong>, <ul>, <li> tags/i.test(p) && /Instruction:/.test(p)) {
    return { kind: 'management-summary', reply: '<p><strong>Mock management summary.</strong> The overall security posture is moderate.</p><ul><li>Key finding: mock finding</li><li>Recommendation: mock recommendation</li></ul>' };
  }

  if (/Return the response as plain text only/i.test(p) && /Instruction:/.test(p)) {
    return { kind: 'report-summary', reply: 'Mock report summary. The overall security posture is moderate.' };
  }

  if (/UI color theme|bright theme/i.test(p)) {
    return { kind: 'theme', reply: JSON.stringify(THEME) };
  }

  if (/consolidated deviation analysis/i.test(p)) {
    const blocks = [];
    let domain = '';
    const byDomain = new Map();
    p.split('\n').forEach((line) => {
      const d = line.match(/^Domain: (.*)$/);
      if (d) { domain = d[1].trim(); if (!byDomain.has(domain)) byDomain.set(domain, []); return; }
      const c = line.match(/^- Control: (.*?)(?: \(.*\))? \| Current score:/);
      if (c && domain) byDomain.get(domain).push(c[1].trim());
    });
    byDomain.forEach((names, dom) => {
      if (!names.length) return;
      blocks.push(`CONTROLS: ${names.join(', ')}\nGAP: Mock gap in ${dom}: ${names.length} control(s) below the threshold.\nRECOMMENDATION: Mock recommendation: close the ${dom} gaps.\nTASK: Mock task: remediate ${dom}`);
    });
    return { kind: 'deviation', reply: blocks.join('\n---\n') || 'GAP: none\nRECOMMENDATION: none' };
  }

  if (/is being UPDATED (from new evidence|with PUBLIC information)/.test(p)) return updateReply(p);

  if (/MATURITY ANSWERS \(choose answerId from here\)/.test(p)) {
    const answerBlock = p.split('MATURITY ANSWERS')[1].split('SECURITY CONTROLS:')[0];
    const answers = matchAll(/^\s*- id=(\d+) \| rating=(\d+)/gm, answerBlock).map((m) => ({ id: Number(m[1]), rating: Number(m[2]) })).sort((a, b) => a.rating - b.rating);
    const controls = matchAll(/^- id=(\d+) \|/gm, p).map((m) => Number(m[1]));
    const lang = (p.match(/written in (\w+)\. Summarise/) || [])[1] || 'English';
    const body = (p.split('<<<BEGIN-DOCUMENT\n')[1] || '').split('\nEND-DOCUMENT>>>')[0];
    const quote = (body.split('\n').map((l) => l.trim()).find((l) => l.length > 24 && !/^[#\[-]/.test(l)) || '').slice(0, 120);
    // deterministic mix of every outcome so that the review can be tested: high, low, comment only, not covered
    const reply = controls.map((id, i) => {
      const kind = i % 4;
      const top = answers[answers.length - 1] || {};
      const mid = answers[Math.floor(answers.length / 2)] || {};
      if (kind === 0) return { controlId: id, answerId: top.id || null, confidence: 0.9, covered: true, comment: `[${lang}] Mock evidence for control ${id}. Section 1.`, source: 'Section 1', quote };
      if (kind === 1) return { controlId: id, answerId: mid.id || null, confidence: 0.45, covered: true, comment: `[${lang}] Partial mock evidence for control ${id}.`, source: 'Section 2', quote: 'This sentence does not occur in the uploaded document.' };
      if (kind === 2) return { controlId: id, answerId: null, confidence: 0.2, covered: true, comment: `[${lang}] Related topics only for control ${id}.`, source: 'Section 3', quote: '' };
      return { controlId: id, answerId: null, confidence: 0, covered: false, comment: '', source: '', quote: '' };
    });
    return { kind: 'import-match', reply: JSON.stringify(reply) };
  }

  return { kind: 'generic', reply: `Mock AI reply: ${p.replace(/\s+/g, ' ').trim().slice(0, 120)}` };
}

function record(entry) {
  entry.n = ++state.seq;
  entry.at = new Date().toISOString();
  state.log.push(entry);
  if (state.log.length > 500) state.log.shift();
  console.log(`[mock-ai] #${entry.n} ${entry.method} ${entry.url} kind=${entry.kind || '-'} mode=${state.mode}`);
}

function providerReply(res, url, payload, reply, citations) {
  if (url.startsWith('/v1/chat/completions')) {
    return send(res, 200, {
      id: 'chatcmpl-mock', object: 'chat.completion', model: payload.model || 'mock-model',
      choices: [{ index: 0, finish_reason: 'stop', message: { role: 'assistant', content: reply } }],
      usage: { prompt_tokens: 1, completion_tokens: 1, total_tokens: 2 },
    });
  }
  if (url.startsWith('/api/chat')) {
    if (payload.stream === false) {
      return send(res, 200, { model: payload.model || 'mock-model', created_at: new Date().toISOString(), message: { role: 'assistant', content: reply }, done: true });
    }
    res.writeHead(200, { 'Content-Type': 'application/x-ndjson' });
    res.write(JSON.stringify({ model: payload.model, message: { role: 'assistant', content: reply }, done: false }) + '\n');
    return res.end(JSON.stringify({ model: payload.model, message: { role: 'assistant', content: '' }, done: true }) + '\n');
  }
  if (url.startsWith('/api/generate')) {
    return send(res, 200, { model: payload.model || 'mock-model', response: reply, done: true });
  }
  if (url.startsWith('/v1/messages')) {
    if (Array.isArray(payload.tools) && payload.tools.length) {
      // Anthropic web_search server tool: tool use, retrieved pages and a text block with citations
      const urls = citations || [];
      const content = [{ type: 'server_tool_use', id: 'srvtoolu_mock', name: 'web_search', input: { query: 'mock' } }];
      content.push({ type: 'web_search_tool_result', tool_use_id: 'srvtoolu_mock', content: urls.map((u) => ({ type: 'web_search_result', url: u, title: 'Mock page' })) });
      content.push({ type: 'text', text: reply, citations: urls.map((u) => ({ type: 'web_search_result_location', url: u, title: 'Mock page', cited_text: 'mock' })) });
      return send(res, 200, { id: 'msg_mock', type: 'message', role: 'assistant', model: payload.model || 'mock-model', content, stop_reason: 'end_turn' });
    }
    return send(res, 200, { id: 'msg_mock', type: 'message', role: 'assistant', model: payload.model || 'mock-model', content: [{ type: 'text', text: reply }], stop_reason: 'end_turn' });
  }
  if (url.startsWith('/v1/responses')) {
    // OpenAI Responses API with the web_search tool: search calls, then a message with url_citation annotations
    const urls = citations || [];
    return send(res, 200, {
      id: 'resp_mock', object: 'response', status: 'completed', model: payload.model || 'mock-model',
      output: [
        { type: 'web_search_call', id: 'ws_mock', status: 'completed', action: { type: 'search', query: 'mock', sources: urls.map((u) => ({ type: 'url', url: u })) } },
        { type: 'message', role: 'assistant', content: [{ type: 'output_text', text: reply, annotations: urls.map((u) => ({ type: 'url_citation', url: u, title: 'Mock page' })) }] },
      ],
    });
  }
  return send(res, 404, { error: 'unknown endpoint ' + url });
}

const server = http.createServer(async (req, res) => {
  const url = req.url || '/';
  const body = await readBody(req);
  let payload = {};
  try { payload = body ? JSON.parse(body) : {}; } catch { payload = {}; }

  if (url.startsWith('/__mock/')) {
    if (url === '/__mock/health') return send(res, 200, { ok: true, mode: state.mode, requests: state.seq });
    if (url === '/__mock/log') return send(res, 200, state.log);
    if (url === '/__mock/reset') { state.log = []; state.mode = 'ok'; state.delayMs = 0; return send(res, 200, { ok: true }); }
    if (url === '/__mock/mode') {
      state.mode = payload.mode || 'ok';
      state.delayMs = Number(payload.delayMs || 0);
      return send(res, 200, { ok: true, mode: state.mode, delayMs: state.delayMs });
    }
    return send(res, 404, { error: 'unknown control endpoint' });
  }

  if (req.method === 'GET' && (url === '/api/tags' || url === '/v1/models')) {
    record({ method: req.method, url, kind: 'models' });
    if (url === '/api/tags') return send(res, 200, { models: [{ name: 'mock-model', model: 'mock-model' }] });
    return send(res, 200, { object: 'list', data: [{ id: 'mock-model', object: 'model' }] });
  }

  const chat = url.startsWith('/v1/chat/completions') || url.startsWith('/api/chat') || url.startsWith('/api/generate') || url.startsWith('/v1/messages') || url.startsWith('/v1/responses');
  if (req.method === 'POST' && chat) {
    // the OpenAI Responses API sends the prompt as "input"
    const prompt = typeof payload.input === 'string' ? payload.input : lastUserPrompt(payload);
    const { kind, reply, citations } = classify(prompt);
    record({
      method: req.method, url, kind, model: payload.model,
      auth: { authorization: !!req.headers.authorization, apiKeyHeader: !!req.headers['api-key'] },
      // the document import tests need the whole prompt (they check which part of a long document was sent); so do the update tests
      prompt: kind === 'import-match' || kind === 'update-compile' || kind === 'web-update' ? prompt : prompt.slice(0, 4000),
      promptLength: prompt.length,
      tools: Array.isArray(payload.tools) ? payload.tools.map((t) => t.type) : undefined,
    });
    const respond = () => {
      if (state.mode === 'http500') return send(res, 500, { error: { message: 'mock provider failure', type: 'server_error' } });
      if (state.mode === 'invalid-json') return send(res, 200, '<<this is not json>>', 'text/plain');
      if (state.mode === 'empty') return providerReply(res, url, payload, '', citations);
      return providerReply(res, url, payload, reply, citations);
    };
    if (state.mode === 'timeout') return undefined; // never answers; the client gives up
    if (state.mode === 'slow' || state.delayMs > 0) return void setTimeout(respond, state.delayMs || 3000);
    return respond();
  }

  record({ method: req.method, url, kind: 'unknown' });
  return send(res, 404, { error: 'not found: ' + url });
});

server.listen(PORT, '127.0.0.1', () => console.log(`[mock-ai] listening on http://127.0.0.1:${PORT}`));
