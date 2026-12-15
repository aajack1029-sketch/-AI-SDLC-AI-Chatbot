// 把原始的請求結果整理成評測數字：延遲 P50/P95、Gemini 呼叫次數、檢索命中率、意圖準確率。
import { mean, round, summarize } from './stats.mjs';

export const STAGES = ['classify', 'retrieval', 'rerank', 'llm_answer'];

export const GROUP_LABELS = {
  ENVIRONMENT_DOC: '環境文件',
  DAILY_STATUS: '日報查詢',
  GITHUB_SDLC: 'GitHub 事件',
  HANDOVER_SUMMARY: '交接摘要',
  ONBOARDING_GUIDE: '新人導引',
  ONBOARDING_FLOW: '新人流程',
  GENERAL_CHAT: '一般對話',
  GUARDRAIL_BLOCKED: '安全攔截',
  RBAC_DENIED: '權限拒絕',
  NO_DATA: '查無資料',
  VALIDATION_ERROR: '輸入驗證',
  ERROR: '系統錯誤',
};

/** 標準答案測試集裡需要特別處理的題目。 */
export const GROUND_TRUTH_OVERRIDES = {
  'TC-005': { skip: '需要 GitHub MCP 與即時 GitHub 資料' },
  'TC-012': { expectStatus: 'GUARDRAIL_BLOCKED' },
  // 停滯偵測由程式排版、不引用日報編號，改檢查回答是否用了問題中的期間並得到「沒有發現停滯」
  'TC-011': { expectAnswerContains: ['2026-11-03', '2026-11-05', '沒有發現停滯'] },
  // 陳大明的 SSO 任務 11/18–11/23 連續卡關，停滯偵測一定會列出（同樣不引用日報編號）
  'TC-024': { expectAnswerContains: ['陳大明', '整合 SSO 登入流程到前端管理介面', '連續卡關'] },
  // IT 工單草稿由 ItTicketHandler 產生，回覆會寫「尚未建立」，不引用任何來源
  'TC-022': { expectAnswerContains: ['尚未建立'] },
  'TC-013': { skip: '需要以一般員工身分提問；評測用主管帳號，不納入', expectStatus: 'RBAC_DENIED' },
  'TC-020': { expectNoSources: true },
};

export function groupKey(run) {
  if (run.status && run.status !== 'SUCCESS') return run.status;
  return (run.intents && run.intents[0]) || 'UNKNOWN';
}

export function labelOf(key) {
  return GROUP_LABELS[key] || key;
}

function toArray(value) {
  return Array.isArray(value) ? value : value === undefined || value === null ? [] : [value];
}

/** 這一次回答有沒有引用到標準答案要求的來源。 */
export function evaluateGroundTruth(testCase, run) {
  const override = GROUND_TRUTH_OVERRIDES[testCase.test_id] || {};
  if (override.expectStatus) {
    const pass = run.status === override.expectStatus;
    return { kind: 'status', pass, hit_any: pass, hit_all: pass };
  }
  if (override.expectAnswerContains) {
    const answer = String(run.answer || '');
    const pass = run.http_status === 200 && override.expectAnswerContains.every((text) => answer.includes(text));
    return { kind: 'answer_text', pass, hit_any: pass, hit_all: pass };
  }
  if (override.expectNoSources) {
    const pass = run.http_status === 200 && (run.references || []).length === 0;
    return { kind: 'no_sources', pass, hit_any: pass, hit_all: pass };
  }
  const expected = toArray(testCase.expected_source);
  if (expected.length === 0) {
    // 防幻覺題（查無日期／專案／人員）：標準答案本來就沒有來源，答對的表現是不引用任何來源
    const pass = run.http_status === 200 && (run.references || []).length === 0;
    return { kind: 'no_sources', pass, hit_any: pass, hit_all: pass };
  }
  const cited = (run.references || []).map((ref) => String(ref.reference || ''));
  const answer = String(run.answer || '');
  const found = expected.map((id) => cited.some((c) => c === id) || answer.includes(id));
  const hitAny = found.some(Boolean);
  const hitAll = found.length > 0 && found.every(Boolean);
  return { kind: 'sources', pass: hitAll, hit_any: hitAny, hit_all: hitAll };
}

export function evaluateIntent(testCase, run) {
  const expected = toArray(testCase.expected_intent).map(String).sort();
  const actual = toArray(run.intents).map(String).sort();
  const correct = expected.length === actual.length && expected.every((v, i) => v === actual[i]);
  return { correct };
}

function stageMeans(runsWithMetrics) {
  const result = {};
  for (const stage of STAGES) {
    result[stage] = round(mean(runsWithMetrics.map((r) => r.metrics.stages_ms?.[stage] ?? 0)), 0);
  }
  const others = runsWithMetrics.map((r) => {
    const used = STAGES.reduce((sum, s) => sum + (r.metrics.stages_ms?.[s] ?? 0), 0);
    return Math.max(0, (r.metrics.server_ms ?? 0) - used);
  });
  result.other = round(mean(others), 0);
  return result;
}

function summarizeGroup(runs) {
  const latencies = runs.map((r) => r.client_ms);
  const withMetrics = runs.filter((r) => r.metrics && typeof r.metrics.gemini_calls === 'number');
  return {
    n: runs.length,
    latency_ms: Object.fromEntries(
      Object.entries(summarize(latencies)).map(([k, v]) => [k, k === 'n' ? v : round(v, 0)])),
    gemini_calls_mean: withMetrics.length ? round(mean(withMetrics.map((r) => r.metrics.gemini_calls)), 2) : null,
    gemini_calls_max: withMetrics.length ? Math.max(...withMetrics.map((r) => r.metrics.gemini_calls)) : null,
    server_ms_mean: withMetrics.length ? round(mean(withMetrics.map((r) => r.metrics.server_ms)), 0) : null,
    stages_mean_ms: withMetrics.length ? stageMeans(withMetrics) : null,
  };
}

/** Gemini 結束原因與 token 用量 (後端 GeminiDiagnosticsAdvisor 提供)。thinking 以 總數 − 輸入 − 輸出 估算。 */
export function summarizeDiagnostics(runs) {
  const reasons = {};
  const completion = [];
  const thinking = [];
  const nonStop = [];
  let observedRuns = 0;
  for (const run of runs) {
    const counts = run.metrics?.counts;
    if (!counts) continue;
    const finishKeys = Object.keys(counts).filter((k) => k.startsWith('finish.'));
    if (finishKeys.length === 0) continue;
    observedRuns++;
    for (const key of finishKeys) {
      const reason = key.slice('finish.'.length);
      reasons[reason] = (reasons[reason] || 0) + counts[key];
      if (reason !== 'STOP') nonStop.push({ test_id: run.test_id, attempt: run.attempt, reason, answer_length: (run.answer || '').length });
    }
    if (typeof counts['tokens.completion'] === 'number') completion.push(counts['tokens.completion']);
    if (['tokens.total', 'tokens.prompt', 'tokens.completion'].every((k) => typeof counts[k] === 'number')) {
      thinking.push(Math.max(0, counts['tokens.total'] - counts['tokens.prompt'] - counts['tokens.completion']));
    }
  }
  return {
    observed_runs: observedRuns,
    finish_reasons: reasons,
    non_stop: nonStop,
    completion_tokens_mean: completion.length ? round(mean(completion), 0) : null,
    completion_tokens_max: completion.length ? Math.max(...completion) : null,
    thinking_tokens_mean_estimate: thinking.length ? round(mean(thinking), 0) : null,
    thinking_tokens_max_estimate: thinking.length ? Math.max(...thinking) : null,
  };
}

function rate(numerator, denominator) {
  return denominator === 0 ? null : round((numerator / denominator) * 100, 1);
}

/** 每題的「所有重複都通過」比例，衡量回答是否穩定。 */
function stableRate(byCase) {
  const cases = Object.values(byCase);
  return rate(cases.filter((results) => results.every(Boolean)).length, cases.length);
}

export function aggregate({ runs, meta }) {
  const ok = runs.filter((r) => r.http_status === 200 && r.client_ms != null);
  const groups = {};
  for (const run of ok) {
    (groups[groupKey(run)] ||= []).push(run);
  }
  const summaryGroups = Object.fromEntries(
    Object.entries(groups)
      .sort((a, b) => b[1].length - a[1].length)
      .map(([key, list]) => [key, { label: labelOf(key), ...summarizeGroup(list) }]));

  const gtRuns = ok.filter((r) => r.suite === 'ground_truth');
  const gtEval = gtRuns.map((r) => ({ run: r, ...evaluateGroundTruth(r.testCase, r) }));
  const gtByCase = {};
  for (const e of gtEval) (gtByCase[e.run.test_id] ||= []).push(e.pass);

  const intentRuns = ok.filter((r) => r.suite === 'intent');
  const intentEval = intentRuns.map((r) => ({ run: r, ...evaluateIntent(r.testCase, r) }));
  const intentByCase = {};
  for (const e of intentEval) (intentByCase[e.run.test_id] ||= []).push(e.correct);

  const errors = runs.filter((r) => r.http_status !== 200 || r.client_ms == null);
  return {
    meta: {
      ...meta,
      total_requests: runs.length,
      ok_requests: ok.length,
      failed_requests: errors.length,
      rate_limited_retries: runs.reduce((sum, r) => sum + (r.rate_limited_retries || 0), 0),
      metrics_available: ok.some((r) => r.metrics && typeof r.metrics.gemini_calls === 'number'),
    },
    overall: { label: '全部', ...summarizeGroup(ok) },
    groups: summaryGroups,
    diagnostics: summarizeDiagnostics(ok),
    ground_truth: {
      runs: gtEval.length,
      cases: Object.keys(gtByCase).length,
      hit_any_rate: rate(gtEval.filter((e) => e.hit_any).length, gtEval.length),
      hit_all_rate: rate(gtEval.filter((e) => e.hit_all).length, gtEval.length),
      stable_case_rate: stableRate(gtByCase),
      failed_cases: Object.entries(gtByCase)
        .filter(([, results]) => results.some((r) => !r))
        .map(([id, results]) => ({ test_id: id, passed: results.filter(Boolean).length, runs: results.length })),
    },
    intent: {
      runs: intentEval.length,
      cases: Object.keys(intentByCase).length,
      accuracy: rate(intentEval.filter((e) => e.correct).length, intentEval.length),
      stable_case_rate: stableRate(intentByCase),
      wrong: intentEval.filter((e) => !e.correct).map((e) => ({
        test_id: e.run.test_id,
        expected: e.run.testCase.expected_intent,
        actual: e.run.intents,
      })),
    },
    errors: errors.map((r) => ({
      test_id: r.test_id, http_status: r.http_status, error: r.error, attempt: r.attempt,
    })),
  };
}
