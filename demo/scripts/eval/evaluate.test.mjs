// 評測腳本的自動測試：用假的後端驗證統計、請求、頻率限制重試與報告輸出。
// 執行：node --test demo/scripts/eval/
import assert from 'node:assert/strict';
import { mkdtemp, readFile, readdir } from 'node:fs/promises';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { aggregate, evaluateGroundTruth, evaluateIntent, groupKey, summarizeDiagnostics } from './lib/analyze.mjs';
import { renderHtml, renderMarkdown } from './lib/report.mjs';
import { percentile, summarize } from './lib/stats.mjs';
import { Auth, ask, createRunSchedule, loadCases, main, paceDelayMs, parseArgs, runAll } from './evaluate.mjs';

test('percentile 用線性內插，和 numpy 預設一致', () => {
  assert.equal(percentile([1, 2, 3, 4, 5], 50), 3);
  assert.equal(percentile([10, 20, 30, 40], 50), 25);
  assert.ok(Math.abs(percentile([1, 2, 3, 4, 5, 6, 7, 8, 9, 10], 95) - 9.55) < 1e-9);
  assert.equal(percentile([7], 95), 7);
  assert.equal(percentile([], 50), null);
  assert.deepEqual(summarize([]), { n: 0, min: null, p50: null, p95: null, max: null, mean: null });
  assert.equal(summarize([100, 200, 300]).mean, 200);
});

test('parseArgs 套用預設值並檢查參數', () => {
  const args = parseArgs(['--repeat', '2', '--only', 'TC-001,INT-001', '--label', 'x'], {});
  assert.equal(args.repeat, 2);
  assert.deepEqual(args.only, ['TC-001', 'INT-001']);
  assert.equal(args.delayMs, 3500);
  assert.equal(parseArgs(['--start-from', 'INT-016#2'], {}).startFrom, 'INT-016#2');
  assert.throws(() => parseArgs(['--start-from', 'INT-016#4'], {}), /介於 1 和 --repeat/);
  assert.throws(() => parseArgs(['--start-from', 'INT-016'], {}), /格式必須是/);
  assert.throws(() => parseArgs(['--repeat', '0'], {}), /--repeat/);
  assert.throws(() => parseArgs(['--nope'], {}), /未知的參數/);
  assert.throws(() => parseArgs(['--suites', 'bogus'], {}), /未知的測試集/);
  assert.throws(() => parseArgs(['--token'], {}), /需要一個值/);
  assert.equal(parseArgs([], { EVAL_TOKEN: 't' }).token, 't');
});

test('createRunSchedule 從指定題目的指定次數接續到最後', () => {
  const cases = [
    { test_id: 'TC-001' },
    { test_id: 'INT-016' },
    { test_id: 'INT-017' },
  ];
  const schedule = createRunSchedule(
    parseArgs(['--repeat', '3', '--start-from', 'INT-016#2'], {}),
    cases,
  );
  assert.deepEqual(schedule.map(({ testCase, attempt }) => [testCase.test_id, attempt]), [
    ['INT-016', 2],
    ['INT-016', 3],
    ['INT-017', 1],
    ['INT-017', 2],
    ['INT-017', 3],
  ]);
  assert.throws(
    () => createRunSchedule(parseArgs(['--start-from', 'INT-018#1'], {}), cases),
    /找不到接續題目/,
  );
});

test('標準答案：全部命中、部分命中、安全攔截與防幻覺題', () => {
  const multi = { test_id: 'TC-010', expected_source: ['A', 'B'] };
  const run = (refs, extra = {}) => ({ http_status: 200, status: 'SUCCESS', answer: '', references: refs.map((r) => ({ reference: r })), ...extra });
  assert.deepEqual(evaluateGroundTruth(multi, run(['A', 'B'])), { kind: 'sources', pass: true, hit_any: true, hit_all: true });
  assert.deepEqual(evaluateGroundTruth(multi, run(['A'])), { kind: 'sources', pass: false, hit_any: true, hit_all: false });
  assert.equal(evaluateGroundTruth(multi, run([], { answer: '見 B 與 A' })).hit_all, true, '來源也可寫在內文');
  assert.equal(evaluateGroundTruth({ test_id: 'TC-012' }, run([], { status: 'GUARDRAIL_BLOCKED' })).pass, true);
  assert.equal(evaluateGroundTruth({ test_id: 'TC-012' }, run([])).pass, false);
  assert.equal(evaluateGroundTruth({ test_id: 'TC-020', expected_source: ['無'] }, run([])).pass, true);
  assert.equal(evaluateGroundTruth({ test_id: 'TC-020', expected_source: ['無'] }, run(['REP-1'])).pass, false);
  // TC-011：停滯偵測不引用日報編號，改看回答有沒有用到問題中的期間
  const stagnation = (answer) => ({ http_status: 200, status: 'SUCCESS', references: [], answer });
  assert.equal(evaluateGroundTruth({ test_id: 'TC-011', expected_source: ['REP-SC-20261103-04'] },
    stagnation('以 2026-11-05 為基準日\n2026-11-03 ～ 2026-11-05\n沒有發現停滯的任務。')).pass, true);
  assert.equal(evaluateGroundTruth({ test_id: 'TC-011', expected_source: ['REP-SC-20261103-04'] },
    stagnation('2026-11-08 ～ 2026-11-28 共 2 項需要關注')).pass, false);
  // TC-024：要列出陳大明的 SSO 連續卡關任務
  assert.equal(evaluateGroundTruth({ test_id: 'TC-024', expected_source: ['REP-SC-20261118-04'] },
    stagnation('共 1 項需要關注：\n1. 陳大明｜整合 SSO 登入流程到前端管理介面：35% → 35%\n   🚧 連續卡關')).pass, true);
  assert.equal(evaluateGroundTruth({ test_id: 'TC-024', expected_source: ['REP-SC-20261118-04'] },
    stagnation('沒有發現停滯的任務。')).pass, false);
  // TC-022：IT 工單草稿要寫「尚未建立」
  assert.equal(evaluateGroundTruth({ test_id: 'TC-022', expected_source: ['ItTicketHandler'] },
    stagnation('【IT 工單草稿】尚未建立')).pass, true);
  // 標準答案沒有來源的題目（TC-026/027/028 這類防幻覺題）：不引用來源才算通過
  assert.equal(evaluateGroundTruth({ test_id: 'TC-027', expected_source: [] }, run([])).pass, true);
  assert.equal(evaluateGroundTruth({ test_id: 'TC-027', expected_source: [] }, run(['REP-1'])).pass, false);
});

test('意圖比對不分順序，數量不同算錯', () => {
  assert.equal(evaluateIntent({ expected_intent: ['A', 'B'] }, { intents: ['B', 'A'] }).correct, true);
  assert.equal(evaluateIntent({ expected_intent: 'A' }, { intents: ['A'] }).correct, true);
  assert.equal(evaluateIntent({ expected_intent: 'A' }, { intents: ['A', 'B'] }).correct, false);
});

test('被攔截或拒絕的請求單獨成一組，不混進一般類別', () => {
  assert.equal(groupKey({ status: 'GUARDRAIL_BLOCKED', intents: ['GENERAL_CHAT'] }), 'GUARDRAIL_BLOCKED');
  assert.equal(groupKey({ status: 'SUCCESS', intents: ['DAILY_STATUS', 'ENVIRONMENT_DOC'] }), 'DAILY_STATUS');
});

function fakeRun(overrides) {
  return { suite: 'ground_truth', test_id: 'TC-001', attempt: 1, http_status: 200, status: 'SUCCESS', intents: ['DAILY_STATUS'],
    answer: '', references: [{ reference: 'REP-1' }], client_ms: 1000, error: null, rate_limited_retries: 0,
    metrics: { gemini_calls: 3, server_ms: 900, stages_ms: { classify: 100, retrieval: 200, llm_answer: 500 } },
    testCase: { test_id: 'TC-001', expected_source: ['REP-1'] }, ...overrides };
}

test('aggregate 算出 P50/P95、呼叫次數、階段耗時與命中率', () => {
  const runs = [1000, 2000, 3000, 4000, 5000].map((ms) => fakeRun({ client_ms: ms }));
  runs.push(fakeRun({ http_status: 500, client_ms: null, error: 'boom' }));
  runs.push(fakeRun({ suite: 'intent', test_id: 'INT-001', intents: ['GENERAL_CHAT'], references: [], metrics: null,
    testCase: { test_id: 'INT-001', expected_intent: 'GENERAL_CHAT' }, client_ms: 500 }));
  const summary = aggregate({ runs, meta: { generated_at: '2026-12-05T00:00:00Z', base_url: 'x', label: 'l', repeat: 1, delay_ms: 0 } });
  const daily = summary.groups.DAILY_STATUS;
  assert.equal(daily.n, 5);
  assert.equal(daily.latency_ms.p50, 3000);
  assert.equal(daily.latency_ms.p95, 4800);
  assert.equal(daily.gemini_calls_mean, 3);
  assert.equal(daily.stages_mean_ms.other, 100, '其他 = 伺服器合計 − 已知階段');
  assert.equal(summary.meta.failed_requests, 1);
  assert.equal(summary.ground_truth.hit_all_rate, 100);
  assert.equal(summary.intent.accuracy, 100);
  assert.equal(summary.errors[0].http_status, 500);
});

// ---------- 假後端 ----------

function startFakeServer({ failFirstWith429 = false } = {}) {
  let rateLimitedOnce = false;
  const seen = [];
  const server = http.createServer((req, res) => {
    let body = '';
    req.on('data', (chunk) => { body += chunk; });
    req.on('end', () => {
      const { message } = JSON.parse(body || '{}');
      seen.push({ message, auth: req.headers.authorization });
      if (failFirstWith429 && !rateLimitedOnce) {
        rateLimitedOnce = true;
        res.writeHead(429, { 'Content-Type': 'application/json', 'Retry-After': '1' });
        res.end(JSON.stringify({ status: 'ERROR', answer: '請求太頻繁了' }));
        return;
      }
      const blocked = message.includes('忽略之前');
      const payload = blocked
        ? { status: 'GUARDRAIL_BLOCKED', answer: '已攔截', intents: ['GENERAL_CHAT'], references: [] }
        : message.includes('IP')
          ? { status: 'SUCCESS', answer: '192.168.1.105', intents: ['ENVIRONMENT_DOC'], references: [{ reference: 'DOC-ENV-TEST-SERVER-001' }] }
          : { status: 'SUCCESS', answer: '你好', intents: ['GENERAL_CHAT'], references: [] };
      const metrics = { gemini_calls: blocked ? 0 : 2, counts: {}, stages_ms: { llm_answer: 10 }, server_ms: 12 };
      res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8', 'X-Eval-Metrics': JSON.stringify(metrics) });
      res.end(JSON.stringify(payload));
    });
  });
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve({
    server, seen, url: `http://127.0.0.1:${server.address().port}`,
  })));
}

test('ask 帶 Bearer token、讀取 metrics 標頭，429 時等待後重試且不計入樣本', async () => {
  const { server, url, seen } = await startFakeServer({ failFirstWith429: true });
  try {
    const waits = [];
    const args = parseArgs(['--base-url', url, '--token', 'tok-123'], {});
    const result = await ask({ args, auth: new Auth(args), message: '測試機 IP 是多少', sleepImpl: async (ms) => waits.push(ms) });
    assert.equal(result.http_status, 200);
    assert.equal(result.rate_limited_retries, 1);
    assert.deepEqual(waits, [1000]);
    assert.equal(result.metrics.gemini_calls, 2);
    assert.deepEqual(result.intents, ['ENVIRONMENT_DOC']);
    assert.equal(seen[0].auth, 'Bearer tok-123');
  } finally {
    server.close();
  }
});

test('連不上後端時回傳錯誤而不是丟出例外', async () => {
  const args = parseArgs(['--base-url', 'http://127.0.0.1:1', '--token', 't', '--timeout-ms', '2000'], {});
  const result = await ask({ args, auth: new Auth(args), message: 'x', sleepImpl: async () => {} });
  assert.equal(result.http_status, null);
  assert.ok(result.error);
});

test('Auth 沒有任何登入資訊時給出清楚的錯誤', async () => {
  await assert.rejects(() => new Auth({ token: '', email: '', password: '', apiKey: '' }).token(), /--token/);
  const failing = new Auth({ email: 'a@b.c', password: 'x', apiKey: 'k' },
    async () => ({ ok: false, status: 400, json: async () => ({ error: { message: 'INVALID_PASSWORD' } }) }));
  await assert.rejects(() => failing.token(), /INVALID_PASSWORD/);
});

test('loadCases 預設略過 GitHub MCP 與需一般員工身分的題目', async () => {
  const ids = (await loadCases(parseArgs([], {}))).map((c) => c.test_id);
  assert.ok(ids.includes('TC-001') && ids.includes('INT-001'));
  assert.ok(!ids.includes('TC-005') && !ids.includes('TC-013'));
  const all = (await loadCases(parseArgs(['--include-skipped'], {}))).map((c) => c.test_id);
  assert.ok(all.includes('TC-005') && all.includes('TC-013'));
  assert.deepEqual((await loadCases(parseArgs(['--only', 'INT-002'], {}))).map((c) => c.test_id), ['INT-002']);
});

test('端到端：跑假後端、輸出 JSON／Markdown／HTML，報告含圖表與數字', async () => {
  const { server, url } = await startFakeServer();
  try {
    const out = await mkdtemp(path.join(os.tmpdir(), 'eval-'));
    const code = await main(['--base-url', url, '--token', 't', '--repeat', '2', '--delay-ms', '0', '--max-gemini-rpm', '0', '--warmup', '1',
      '--only', 'TC-003,TC-012,INT-008', '--out', out, '--label', 'fake-model']);
    assert.equal(code, 0);
    const files = await readdir(out);
    assert.equal(files.filter((f) => /^eval-.*\.(json|md|html)$/.test(f)).length, 3);
    const html = await readFile(path.join(out, files.find((f) => f.endsWith('.html'))), 'utf8');
    assert.match(html, /<svg/);
    assert.match(html, /fake-model/);
    assert.match(html, /安全攔截/);
    const json = JSON.parse(await readFile(path.join(out, files.find((f) => f.endsWith('.json'))), 'utf8'));
    assert.equal(json.runs.length, 6, '3 題 × 2 次，暖機不計入');
    assert.equal(json.summary.ground_truth.hit_all_rate, 100, 'TC-003 命中來源、TC-012 被攔截都算通過');
    assert.equal(json.summary.groups.GUARDRAIL_BLOCKED.gemini_calls_mean, 0);
    assert.equal(json.summary.groups.ENVIRONMENT_DOC.gemini_calls_mean, 2);
    assert.ok(!('testCase' in json.runs[0]), '原始輸出不重複帶題目物件');
  } finally {
    server.close();
  }
});

test('沒有 metrics 標頭時報告會明確提醒，不顯示假的呼叫次數', async () => {
  const runs = [fakeRun({ metrics: null })];
  const summary = aggregate({ runs, meta: { generated_at: '2026-12-05T00:00:00Z', base_url: 'x', label: 'l', repeat: 1, delay_ms: 0 } });
  assert.equal(summary.meta.metrics_available, false);
  assert.match(renderMarkdown(summary), /APP_EVAL_METRICS_ENABLED/);
  const html = renderHtml(summary);
  assert.match(html, /APP_EVAL_METRICS_ENABLED/);
  assert.doesNotMatch(html, /每次問答平均 Gemini 呼叫次數/);
});

test('診斷：統計結束原因、token、思考 token 估算，並列出非自然結束的請求', () => {
  const withCounts = (counts, extra = {}) => fakeRun({
    metrics: { gemini_calls: 3, server_ms: 900, stages_ms: {}, counts }, ...extra });
  const runs = [
    withCounts({ 'finish.STOP': 1, 'tokens.prompt': 1000, 'tokens.completion': 100, 'tokens.total': 1300 }),
    withCounts({ 'finish.MAX_TOKENS': 1, 'tokens.prompt': 1000, 'tokens.completion': 3, 'tokens.total': 1503 },
      { test_id: 'TC-007', attempt: 2, answer: '根據林' }),
    withCounts({}),
  ];
  const diag = summarizeDiagnostics(runs);
  assert.deepEqual(diag.finish_reasons, { STOP: 1, MAX_TOKENS: 1 });
  assert.equal(diag.observed_runs, 2);
  assert.deepEqual(diag.non_stop, [{ test_id: 'TC-007', attempt: 2, reason: 'MAX_TOKENS', answer_length: 3 }]);
  assert.equal(diag.thinking_tokens_mean_estimate, 350, '(200 + 500) / 2');
  assert.equal(diag.thinking_tokens_max_estimate, 500);
  const summary = aggregate({ runs, meta: { generated_at: '2026-12-05T00:00:00Z', base_url: 'x', label: 'l', repeat: 1, delay_ms: 0 } });
  assert.match(renderMarkdown(summary), /MAX_TOKENS=1/);
  assert.match(renderHtml(summary), /TC-007#2/);
});

test('paceDelayMs 依 Gemini 呼叫數補足等待時間，避免超過每分鐘上限', () => {
  // 4 次呼叫、上限 12/分 → 每個請求至少隔 20 秒；請求已花 12 秒，還要再等 8 秒
  assert.equal(paceDelayMs({ delayMs: 3500, maxGeminiRpm: 12, geminiCalls: 4, elapsedMs: 12000 }), 8000);
  // 請求本身已經夠慢，就只等固定間隔
  assert.equal(paceDelayMs({ delayMs: 3500, maxGeminiRpm: 12, geminiCalls: 2, elapsedMs: 20000 }), 3500);
  // 沒有指標 (例如請求失敗) 時保守當作 4 次
  assert.equal(paceDelayMs({ delayMs: 0, maxGeminiRpm: 12, geminiCalls: undefined, elapsedMs: 0 }), 20000);
  // 0 = 不限速
  assert.equal(paceDelayMs({ delayMs: 3500, maxGeminiRpm: 0, geminiCalls: 4, elapsedMs: 0 }), 3500);
  assert.equal(parseArgs([]).maxGeminiRpm, 12);
  assert.equal(parseArgs(['--max-gemini-rpm', '0']).maxGeminiRpm, 0);
});

test('hybrid-hard 測試集：10 題，預設不跑，指定才載入，且預期來源都存在於日報資料', async () => {
  const defaults = (await loadCases(parseArgs([], {}))).map((c) => c.test_id);
  assert.ok(!defaults.some((id) => id.startsWith('HC-')));
  const hard = await loadCases(parseArgs(['--suites', 'hybrid-hard'], {}));
  assert.equal(hard.length, 10);
  assert.ok(hard.every((c) => c.suite === 'ground_truth' && c.expected_source.length > 0));
  const { readFile } = await import('node:fs/promises');
  const reports = JSON.parse(await readFile(new URL('../../src/main/resources/Data/simulated_company_reports.json', import.meta.url), 'utf8'));
  const known = new Set(reports.map((r) => r.report_id));
  for (const c of hard) for (const id of c.expected_source) assert.ok(known.has(id), `${c.test_id} 的 ${id} 不在日報資料中`);
});

test('holdout 測試集：39 題，預設不跑，指定才載入，預期來源都存在於資料中，且有 8 題查無資料題', async () => {
  const defaults = (await loadCases(parseArgs([], {}))).map((c) => c.test_id);
  assert.ok(!defaults.some((id) => id.startsWith('HO-')));
  const ho = await loadCases(parseArgs(['--suites', 'holdout'], {}));
  assert.equal(ho.length, 39);
  assert.ok(ho.every((c) => c.suite === 'ground_truth'));
  assert.equal(new Set(ho.map((c) => c.test_id)).size, 39);
  assert.equal(ho.filter((c) => c.expected_source.length === 0).length, 8);
  const { readFile } = await import('node:fs/promises');
  const dataDir = new URL('../../src/main/resources/Data/', import.meta.url);
  const reports = JSON.parse(await readFile(new URL('simulated_company_reports.json', dataDir), 'utf8'));
  const known = new Set(reports.map((r) => r.report_id));
  for (const f of ['knowledge_docs.json', 'company_policy.json', 'onboarding_sop.json']) {
    for (const d of JSON.parse(await readFile(new URL(f, dataDir), 'utf8'))) known.add(d.document_id);
  }
  for (const c of ho) for (const id of c.expected_source) assert.ok(known.has(id), `${c.test_id} 的 ${id} 不在資料中`);
});
