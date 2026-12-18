#!/usr/bin/env node
// 評測腳本 (Step 5h)：對執行中的後端送出標準答案題與意圖題，量測回應時間 P50/P95、Gemini 呼叫次數、
// 檢索命中率與意圖準確率，輸出 JSON、Markdown 與含圖表的 HTML 報告。只需要 Node 18+，不用安裝套件。
//
// 用法 (在 demo 資料夾)：
//   node scripts/eval/evaluate.mjs --email mgr@example.com --password ... --api-key <Firebase Web API Key>
//   node scripts/eval/evaluate.mjs --token <Firebase ID token>
// 更多說明見 docs/progress/step5h-2-evaluation.md
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { aggregate, GROUND_TRUTH_OVERRIDES } from './lib/analyze.mjs';
import { renderHtml, renderMarkdown } from './lib/report.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const demoRoot = path.resolve(here, '..', '..');

export function parseArgs(argv, env = process.env) {
  const args = {
    baseUrl: env.EVAL_BASE_URL || 'http://127.0.0.1:8080',
    token: env.EVAL_TOKEN || '',
    email: env.EVAL_EMAIL || '',
    password: env.EVAL_PASSWORD || '',
    apiKey: env.FIREBASE_API_KEY || '',
    repeat: 3,
    delayMs: 3500,
    maxGeminiRpm: 12,
    warmup: 1,
    label: 'not specified',
    suites: ['ground-truth', 'intent'],
    includeSkipped: false,
    only: [],
    startFrom: '',
    out: path.join(demoRoot, 'target', 'eval'),
    timeoutMs: 120000,
    help: false,
  };
  const valueOf = (i, name) => {
    if (i + 1 >= argv.length) throw new Error(`${name} 需要一個值`);
    return argv[i + 1];
  };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    switch (a) {
      case '--base-url': args.baseUrl = valueOf(i++, a); break;
      case '--token': args.token = valueOf(i++, a); break;
      case '--email': args.email = valueOf(i++, a); break;
      case '--password': args.password = valueOf(i++, a); break;
      case '--api-key': args.apiKey = valueOf(i++, a); break;
      case '--repeat': args.repeat = Number(valueOf(i++, a)); break;
      case '--delay-ms': args.delayMs = Number(valueOf(i++, a)); break;
      case '--max-gemini-rpm': args.maxGeminiRpm = Number(valueOf(i++, a)); break;
      case '--warmup': args.warmup = Number(valueOf(i++, a)); break;
      case '--label': args.label = valueOf(i++, a); break;
      case '--suites': args.suites = valueOf(i++, a).split(',').map((s) => s.trim()).filter(Boolean); break;
      case '--only': args.only = valueOf(i++, a).split(',').map((s) => s.trim()).filter(Boolean); break;
      case '--start-from': args.startFrom = valueOf(i++, a).trim(); break;
      case '--out': args.out = path.resolve(valueOf(i++, a)); break;
      case '--timeout-ms': args.timeoutMs = Number(valueOf(i++, a)); break;
      case '--include-skipped': args.includeSkipped = true; break;
      case '--help': case '-h': args.help = true; break;
      default: throw new Error(`未知的參數：${a}`);
    }
  }
  if (!Number.isInteger(args.repeat) || args.repeat < 1) throw new Error('--repeat 必須是 1 以上的整數');
  if (args.startFrom) {
    const match = /^([A-Z]+-\d+)#([1-9]\d*)$/i.exec(args.startFrom);
    if (!match) throw new Error('--start-from 格式必須是 TEST-ID#次數，例如 INT-016#2');
    const attempt = Number(match[2]);
    if (!Number.isSafeInteger(attempt) || attempt > args.repeat) {
      throw new Error('--start-from 的次數必須介於 1 和 --repeat 之間');
    }
    args.startFrom = `${match[1].toUpperCase()}#${attempt}`;
  }
  if (!Number.isFinite(args.delayMs) || args.delayMs < 0) throw new Error('--delay-ms 必須是 0 以上的數字');
  if (!Number.isFinite(args.maxGeminiRpm) || args.maxGeminiRpm < 0) throw new Error('--max-gemini-rpm 必須是 0 以上的數字');
  for (const suite of args.suites) {
    if (!['ground-truth', 'intent', 'hybrid-hard', 'holdout'].includes(suite)) throw new Error(`未知的測試集：${suite}`);
  }
  return args;
}

export const HELP = `評測腳本：量測回應時間 P50/P95、Gemini 呼叫次數、檢索命中率與意圖準確率

登入方式 (擇一)：
  --token <ID token>                      直接給 Firebase ID token (約一小時過期)
  --email <e> --password <p> --api-key <k> 用員工／主管帳號登入 (建議，會自動更新 token)
  也可用環境變數 EVAL_TOKEN、EVAL_EMAIL、EVAL_PASSWORD、FIREBASE_API_KEY

選項：
  --base-url <url>     後端位址 (預設 http://127.0.0.1:8080；Node 解析 localhost 可能先走 IPv6 而連不上)
  --repeat <n>         每題重複次數 (預設 3)
  --delay-ms <ms>      請求間隔 (預設 3500，約每分鐘 17 次，避開每人每分鐘 20 次的限制)
  --max-gemini-rpm <n> 每分鐘最多呼叫 Gemini 幾次 (預設 12；免費額度上限是 15，超過會被限流並讓延遲暴增。0 = 不限速)
  --warmup <n>         正式開始前先送幾個不計入的暖機請求 (預設 1)
  --suites <list>      ground-truth,intent (預設兩者都跑)；hybrid-hard 為混合檢索困難題 (10 題，需明確指定)；holdout 為獨立出題的測試集 (39 題，需明確指定)
  --only <ids>         只跑指定題號，例如 TC-001,INT-004
  --start-from <id#n>  從指定題目的指定次數接續，例如 INT-016#2
  --label <文字>       寫進報告的模型／環境標記，例如 gemini-2.5-flash
  --out <資料夾>       輸出位置 (預設 demo/target/eval)
  --include-skipped    連預設略過的題目 (GitHub MCP、需一般員工身分) 也跑
`;

// ---------- 登入 ----------

export class Auth {
  constructor({ token, email, password, apiKey }, fetchImpl = fetch) {
    this.staticToken = token;
    this.email = email;
    this.password = password;
    this.apiKey = apiKey;
    this.fetch = fetchImpl;
    this.cached = null;
    this.cachedAt = 0;
  }

  async token() {
    if (this.staticToken) return this.staticToken;
    const fortyMinutes = 40 * 60 * 1000;
    if (this.cached && Date.now() - this.cachedAt < fortyMinutes) return this.cached;
    if (!this.email || !this.password || !this.apiKey) {
      throw new Error('需要 --token，或 --email、--password、--api-key');
    }
    const response = await this.fetch(
      `https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=${encodeURIComponent(this.apiKey)}`,
      { method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email: this.email, password: this.password, returnSecureToken: true }) });
    const body = await response.json().catch(() => ({}));
    if (!response.ok || !body.idToken) {
      throw new Error(`Firebase 登入失敗：${body.error?.message || response.status}`);
    }
    this.cached = body.idToken;
    this.cachedAt = Date.now();
    return this.cached;
  }
}

// ---------- 題目 ----------

export async function loadCases(args) {
  const read = async (name) => JSON.parse(await readFile(path.join(demoRoot, 'src', 'main', 'resources', 'Data', name), 'utf8'));
  const cases = [];
  if (args.suites.includes('ground-truth')) {
    for (const testCase of await read('ground_truth_testset.json')) {
      const skip = GROUND_TRUTH_OVERRIDES[testCase.test_id]?.skip;
      if (skip && !args.includeSkipped) continue;
      cases.push({ suite: 'ground_truth', ...testCase });
    }
  }
  if (args.suites.includes('hybrid-hard')) {
    // 混合檢索困難題：格式與標準答案相同，歸在 ground_truth 一併計算命中率與檢索品質
    for (const testCase of await read('hybrid_hard_testset.json')) cases.push({ suite: 'ground_truth', ...testCase });
  }
  if (args.suites.includes('holdout')) {
    // 獨立測試集：由未參與開發的 AI 依資料出題，格式與標準答案相同，歸在 ground_truth 一併計算
    for (const testCase of await read('holdout_testset.json')) cases.push({ suite: 'ground_truth', ...testCase });
  }
  if (args.suites.includes('intent')) {
    for (const testCase of await read('intent_testset.json')) cases.push({ suite: 'intent', ...testCase });
  }
  return args.only.length ? cases.filter((c) => args.only.includes(c.test_id)) : cases;
}

// ---------- 請求 ----------

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

export async function ask({ args, auth, fetchImpl = fetch, message, sleepImpl = sleep }) {
  let rateLimited = 0;
  for (;;) {
    const token = await auth.token();
    const started = performance.now();
    let response;
    try {
      response = await fetchImpl(`${args.baseUrl.replace(/\/$/, '')}/api/v1/chat/query`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json; charset=utf-8', Authorization: `Bearer ${token}` },
        body: JSON.stringify({ message }),
        signal: AbortSignal.timeout(args.timeoutMs),
      });
    } catch (error) {
      return { http_status: null, client_ms: null, error: String(error.message || error), rate_limited_retries: rateLimited };
    }
    if (response.status === 429 && rateLimited < 5) {
      rateLimited++;
      const wait = Number(response.headers.get('retry-after')) || 60;
      console.warn(`被頻率限制擋下 (429)，${wait} 秒後重試…`);
      await sleepImpl(wait * 1000);
      continue;
    }
    const body = await response.json().catch(() => null);
    const clientMs = performance.now() - started;
    let metrics = null;
    const header = response.headers.get('x-eval-metrics');
    if (header) {
      try { metrics = JSON.parse(header); } catch { metrics = null; }
    }
    return {
      http_status: response.status,
      client_ms: clientMs,
      status: body?.status ?? null,
      intents: body?.intents?.length ? body.intents : body?.intent ? [body.intent] : [],
      answer: body?.answer ?? null,
      references: body?.references ?? [],
      metrics,
      error: response.ok ? null : (body?.answer || `HTTP ${response.status}`),
      rate_limited_retries: rateLimited,
    };
  }
}

/** 依剛完成請求的 Gemini 呼叫數，算出還要再等多久才不會超過每分鐘上限。 */
export function paceDelayMs({ delayMs, maxGeminiRpm, geminiCalls, elapsedMs }) {
  if (!maxGeminiRpm) return delayMs;
  const calls = Number.isFinite(geminiCalls) && geminiCalls > 0 ? geminiCalls : 4;
  const needed = (calls * 60000) / maxGeminiRpm - (elapsedMs || 0);
  return Math.max(delayMs, Math.ceil(needed));
}

export function createRunSchedule(args, cases) {
  let startIndex = 0;
  let firstAttempt = 1;
  if (args.startFrom) {
    const [testId, attemptText] = args.startFrom.split('#');
    startIndex = cases.findIndex((testCase) => testCase.test_id === testId);
    if (startIndex < 0) throw new Error(`找不到接續題目：${testId}`);
    firstAttempt = Number(attemptText);
    if (!Number.isInteger(firstAttempt) || firstAttempt < 1 || firstAttempt > args.repeat) {
      throw new Error('--start-from 的次數必須介於 1 和 --repeat 之間');
    }
  }

  return cases.slice(startIndex).flatMap((testCase, index) => {
    const startAttempt = index === 0 ? firstAttempt : 1;
    return Array.from({ length: args.repeat - startAttempt + 1 }, (_, offset) => ({
      testCase,
      attempt: startAttempt + offset,
    }));
  });
}

export async function runAll({ args, auth, cases, fetchImpl = fetch, sleepImpl = sleep, log = console.log }) {
  const schedule = createRunSchedule(args, cases);
  for (let i = 0; i < args.warmup; i++) {
    await ask({ args, auth, fetchImpl, message: '你好', sleepImpl });
    if (args.delayMs) await sleepImpl(args.delayMs);
  }
  const runs = [];
  const total = schedule.length;
  let done = 0;
  for (const { testCase, attempt } of schedule) {
    const result = await ask({ args, auth, fetchImpl, message: testCase.query, sleepImpl });
    runs.push({ suite: testCase.suite, test_id: testCase.test_id, category: testCase.category ?? null,
      query: testCase.query, attempt, testCase, ...result });
    done++;
    log(`[${done}/${total}] ${testCase.test_id} #${attempt} ${result.http_status ?? 'ERR'} `
      + `${result.client_ms == null ? '' : (result.client_ms / 1000).toFixed(2) + 's'} `
      + `${result.metrics ? `gemini×${result.metrics.gemini_calls}` : ''}`
      + `${result.error ? ` ← ${String(result.error).slice(0, 160)}` : ''}`);
    const wait = paceDelayMs({ delayMs: args.delayMs, maxGeminiRpm: args.maxGeminiRpm,
      geminiCalls: result.metrics?.gemini_calls, elapsedMs: result.client_ms });
    if (done < total && wait) await sleepImpl(wait);
  }
  return runs;
}

export async function main(argv = process.argv.slice(2)) {
  const args = parseArgs(argv);
  if (args.help) {
    console.log(HELP);
    return 0;
  }
  const auth = new Auth(args);
  await auth.token(); // 先確認登入可用，失敗就不用空跑
  const cases = await loadCases(args);
  if (cases.length === 0) throw new Error('沒有可執行的題目');
  const schedule = createRunSchedule(args, cases);
  if (args.startFrom) {
    console.log(`從 ${args.startFrom} 接續，共 ${schedule.length} 次請求，約需 ${Math.ceil((schedule.length * (args.delayMs + 3000)) / 60000)} 分鐘以上`);
  } else {
    console.log(`共 ${cases.length} 題 × ${args.repeat} 次，約需 ${Math.ceil((schedule.length * (args.delayMs + 3000)) / 60000)} 分鐘以上`);
  }
  const runs = await runAll({ args, auth, cases });
  const meta = { generated_at: new Date().toISOString(), base_url: args.baseUrl, label: args.label,
    repeat: args.repeat, delay_ms: args.delayMs, suites: args.suites };
  const summary = aggregate({ runs, meta });
  await mkdir(args.out, { recursive: true });
  const stamp = meta.generated_at.replace(/[-:]/g, '').replace(/\..*/, '').replace('T', '-');
  const base = path.join(args.out, `eval-${stamp}`);
  const rawRuns = runs.map(({ testCase, ...rest }) => rest);
  await writeFile(`${base}.json`, JSON.stringify({ summary, runs: rawRuns }, null, 2), 'utf8');
  await writeFile(`${base}.md`, renderMarkdown(summary), 'utf8');
  await writeFile(`${base}.html`, renderHtml(summary), 'utf8');
  console.log(`\n輸出：\n  ${base}.html  (含圖表，用瀏覽器開啟)\n  ${base}.md\n  ${base}.json`);
  if (summary.meta.ok_requests === 0) {
    const first = summary.errors[0];
    console.error(`\n全部請求都失敗了（沒有可統計的資料）。第一個錯誤：HTTP ${first?.http_status ?? '無回應'} ${first?.error ?? ''}\n`
      + '請檢查：後端是否在執行且位址正確 (--base-url)、登入帳號是否為員工或主管、token 是否過期。');
    return 1;
  }
  console.log(`P50 ${(summary.overall.latency_ms.p50 / 1000).toFixed(2)}s / P95 ${(summary.overall.latency_ms.p95 / 1000).toFixed(2)}s，`
    + `成功 ${summary.meta.ok_requests}/${summary.meta.total_requests}`);
  return summary.meta.failed_requests > 0 ? 1 : 0;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main().then((code) => process.exit(code), (error) => {
    console.error(`錯誤：${error.message}`);
    process.exit(2);
  });
}
