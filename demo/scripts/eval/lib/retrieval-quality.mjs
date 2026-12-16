// 檢索品質的離線分析：只用評測結果檔與標準答案的來源編號比對，不呼叫任何模型、不用額度。
// 這是 RAGAS「Context Precision／Context Recall」的簡化版（以來源編號比對，類似 RAGAS 的 ID-based 版本）：
//   精確率 = 回應引用的來源裡，屬於標準答案來源的比例（多引用無關來源會降低）
//   召回率 = 標準答案要求的來源裡，有被引用到的比例
// 注意：這裡看的是「回應引用的來源」，不是檢索階段取回的全部候選；
//       Faithfulness、Answer Relevancy 需要 LLM 當裁判，這個檔案不處理。
import { GROUND_TRUTH_OVERRIDES } from './analyze.mjs';
import { mean, round } from './stats.mjs';

/** 文件類來源寫成「標題 (DOC-XXX-001)」，取括號內的編號；日報來源本來就是編號。 */
export function canonicalId(reference) {
  const text = String(reference || '').trim();
  const match = text.match(/\(([A-Za-z0-9_-]+)\)\s*$/);
  return match ? match[1] : text;
}

function toArray(value) {
  return Array.isArray(value) ? value : value === undefined || value === null ? [] : [value];
}

/** 這個題目是否適合算來源精確率／召回率（有標準來源、沒有被跳過、也不是特殊驗證題）。 */
export function isScorable(testCase) {
  const override = GROUND_TRUTH_OVERRIDES[testCase.test_id] || {};
  if (override.skip || override.expectStatus || override.expectAnswerContains || override.expectNoSources) return false;
  return toArray(testCase.expected_source).length > 0;
}

/** 單次請求的指標。 */
export function scoreRun(testCase, run) {
  const expected = new Set(toArray(testCase.expected_source).map(String));
  const cited = [...new Set((run.references || []).map((ref) => canonicalId(ref.reference)).filter(Boolean))];
  const hits = cited.filter((id) => expected.has(id));
  const precision = cited.length === 0 ? 0 : hits.length / cited.length;
  const recall = hits.length / expected.size;
  const f1 = precision + recall === 0 ? 0 : (2 * precision * recall) / (precision + recall);
  return {
    precision,
    recall,
    f1,
    cited: cited.length,
    extra: cited.length - hits.length,
    exact: cited.length === expected.size && hits.length === expected.size,
    noSources: cited.length === 0,
  };
}

/** 一份評測結果（summary + runs）的整體與逐題指標。 */
export function analyzeRetrieval(report, testCases, only = null) {
  const byId = new Map(testCases.map((c) => [c.test_id, c]));
  const scored = [];
  for (const run of report.runs || []) {
    if (run.suite !== 'ground_truth') continue;
    const testCase = byId.get(run.test_id);
    if (!testCase || !isScorable(testCase)) continue;
    if (only && !only.has(testCase.test_id)) continue;
    scored.push({ testCase, run, score: scoreRun(testCase, run) });
  }
  const summarize = (items) => ({
    runs: items.length,
    precision: round(mean(items.map((i) => i.score.precision)), 3),
    recall: round(mean(items.map((i) => i.score.recall)), 3),
    f1: round(mean(items.map((i) => i.score.f1)), 3),
    exact_rate: items.length ? round(items.filter((i) => i.score.exact).length / items.length, 3) : null,
    extra_source_rate: items.length ? round(items.filter((i) => i.score.extra > 0).length / items.length, 3) : null,
    no_source_rate: items.length ? round(items.filter((i) => i.score.noSources).length / items.length, 3) : null,
  });

  const perCase = new Map();
  for (const item of scored) {
    const list = perCase.get(item.testCase.test_id) || [];
    list.push(item);
    perCase.set(item.testCase.test_id, list);
  }
  const cases = [...perCase.entries()].map(([id, items]) => ({
    test_id: id,
    category: items[0].testCase.category,
    query: items[0].testCase.query,
    ...summarize(items),
  }));

  const perCategory = new Map();
  for (const item of scored) {
    const list = perCategory.get(item.testCase.category) || [];
    list.push(item);
    perCategory.set(item.testCase.category, list);
  }
  const categories = [...perCategory.entries()].map(([category, items]) => ({ category, ...summarize(items) }));

  return {
    label: report.summary?.meta?.label ?? null,
    generated_at: report.summary?.meta?.generated_at ?? null,
    overall: summarize(scored),
    categories,
    cases,
  };
}

const pct = (v) => (v === null || v === undefined ? '—' : `${round(v * 100, 1)}%`);

/** 把一或多份分析結果排成 Markdown（多份時並排比較整體數字）。 */
export function renderRetrievalMarkdown(analyses, names) {
  const lines = ['# 檢索品質分析（來源編號比對）', ''];
  lines.push('只比對「回應引用的來源」與標準答案的來源編號，不呼叫模型。精確率＝引用的來源中屬於標準來源的比例；召回率＝標準來源中被引用到的比例。', '');
  lines.push('## 整體', '');
  lines.push('| 評測 | 請求數 | 精確率 | 召回率 | F1 | 完全吻合 | 多引用無關來源 | 沒有任何來源 |');
  lines.push('|---|---:|---:|---:|---:|---:|---:|---:|');
  analyses.forEach((a, i) => {
    const o = a.overall;
    lines.push(`| ${names[i]} | ${o.runs} | ${pct(o.precision)} | ${pct(o.recall)} | ${pct(o.f1)} | ${pct(o.exact_rate)} | ${pct(o.extra_source_rate)} | ${pct(o.no_source_rate)} |`);
  });
  analyses.forEach((a, i) => {
    lines.push('', `## ${names[i]}：依題型`, '');
    lines.push('| 題型 | 請求數 | 精確率 | 召回率 | 完全吻合 |', '|---|---:|---:|---:|---:|');
    for (const c of a.categories) lines.push(`| ${c.category} | ${c.runs} | ${pct(c.precision)} | ${pct(c.recall)} | ${pct(c.exact_rate)} |`);
    const weak = a.cases.filter((c) => c.exact_rate < 1);
    lines.push('', `### ${names[i]}：沒有每次都完全吻合的題目（${weak.length} 題）`, '');
    if (weak.length === 0) lines.push('（無）');
    else {
      lines.push('| 題號 | 精確率 | 召回率 | 完全吻合 | 問題 |', '|---|---:|---:|---:|---|');
      for (const c of weak) lines.push(`| ${c.test_id} | ${pct(c.precision)} | ${pct(c.recall)} | ${pct(c.exact_rate)} | ${c.query} |`);
    }
  });
  lines.push('');
  return lines.join('\n');
}
