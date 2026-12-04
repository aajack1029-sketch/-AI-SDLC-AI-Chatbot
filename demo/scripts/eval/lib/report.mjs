// 產生 Markdown 摘要與自包含的 HTML 報告 (內嵌 SVG 圖表，不需要網路或套件)。
import { STAGES } from './analyze.mjs';

const STAGE_LABELS = { classify: '意圖分類', retrieval: '向量檢索', rerank: '文件重排', llm_answer: 'Gemini 回答', other: '其他' };
const STAGE_CLASS = { classify: 's1', retrieval: 's2', rerank: 's3', llm_answer: 's4', other: 'sx' };

const esc = (text) => String(text).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const sec = (ms) => (ms === null || ms === undefined ? '—' : (ms / 1000).toFixed(2));
const num = (value, digits = 1) => (value === null || value === undefined ? '—' : Number(value).toFixed(digits));
const pct = (value) => (value === null || value === undefined ? '—' : `${value.toFixed(1)}%`);

function allGroups(summary) {
  return [['ALL', summary.overall], ...Object.entries(summary.groups)];
}

// ---------- Markdown ----------

export function renderMarkdown(summary) {
  const { meta, overall, groups, ground_truth: gt, intent } = summary;
  const lines = [];
  lines.push(`# 評測結果（${meta.generated_at.slice(0, 10)}）`, '');
  lines.push(`- 後端：${meta.base_url}　模型標記：${meta.label}`);
  lines.push(`- 每題重複 ${meta.repeat} 次，請求間隔 ${meta.delay_ms} ms；共 ${meta.total_requests} 個請求，成功 ${meta.ok_requests}，失敗 ${meta.failed_requests}，因頻率限制重試 ${meta.rate_limited_retries} 次`);
  if (!meta.metrics_available) {
    lines.push('- ⚠️ 後端未開啟 `APP_EVAL_METRICS_ENABLED=true`，沒有 Gemini 呼叫次數與分段耗時，只有用戶端量到的延遲。');
  }
  lines.push('', '## 回應時間與 Gemini 呼叫次數', '');
  lines.push('| 類別 | 樣本數 | P50 (秒) | P95 (秒) | 最大 (秒) | 平均 Gemini 呼叫 | 最多 |', '|---|---:|---:|---:|---:|---:|---:|');
  for (const [key, g] of allGroups(summary)) {
    const label = key === 'ALL' ? '**全部**' : `${g.label} (${key})`;
    lines.push(`| ${label} | ${g.n} | ${sec(g.latency_ms.p50)} | ${sec(g.latency_ms.p95)} | ${sec(g.latency_ms.max)} | ${num(g.gemini_calls_mean, 2)} | ${g.gemini_calls_max ?? '—'} |`);
  }
  lines.push('', '> 樣本數少於 20 的類別，P95 會非常接近最大值，只能當參考。Gemini 呼叫次數是應用層的呼叫（意圖分類、重排、回答、一般對話、交接建議）加上每次向量檢索的 Embedding；不含 tool-calling 在單次回答內部多出的往返。');
  if (meta.metrics_available) {
    lines.push('', '## 各階段平均耗時（毫秒，伺服器端）', '');
    lines.push(`| 類別 | ${STAGES.map((s) => STAGE_LABELS[s]).join(' | ')} | 其他 | 伺服器合計 |`, `|---|${'---:|'.repeat(STAGES.length + 2)}`);
    for (const [key, g] of allGroups(summary)) {
      if (!g.stages_mean_ms) continue;
      lines.push(`| ${key === 'ALL' ? '**全部**' : g.label} | ${STAGES.map((s) => g.stages_mean_ms[s]).join(' | ')} | ${g.stages_mean_ms.other} | ${g.server_ms_mean} |`);
    }
  }
  const diag = summary.diagnostics;
  if (diag && diag.observed_runs > 0) {
    lines.push('', '## Gemini 結束原因與 token（診斷回答被截斷）', '');
    lines.push(`- 觀察到 ${diag.observed_runs} 次有 Gemini 回答的請求；結束原因：` + Object.entries(diag.finish_reasons).map(([k, v]) => `${k}=${v}`).join('、'));
    lines.push(`- 輸出 token：平均 ${diag.completion_tokens_mean ?? '—'}，最大 ${diag.completion_tokens_max ?? '—'}；思考 token（估算＝總數−輸入−輸出）：平均 ${diag.thinking_tokens_mean_estimate ?? '—'}，最大 ${diag.thinking_tokens_max_estimate ?? '—'}`);
    if (diag.non_stop.length) {
      lines.push('- 非自然結束的請求：' + diag.non_stop.map((r) => `${r.test_id}#${r.attempt}（${r.reason}，回答 ${r.answer_length} 字）`).join('、'));
    }
  }
  lines.push('', '## 檢索與意圖準確率', '');
  lines.push('| 項目 | 題數 | 請求數 | 結果 |', '|---|---:|---:|---|');
  lines.push(`| 標準答案：引用到全部預期來源 | ${gt.cases} | ${gt.runs} | ${pct(gt.hit_all_rate)} |`);
  lines.push(`| 標準答案：至少引用到一個預期來源 | ${gt.cases} | ${gt.runs} | ${pct(gt.hit_any_rate)} |`);
  lines.push(`| 標準答案：每次重複都通過的題目比例 | ${gt.cases} | ${gt.runs} | ${pct(gt.stable_case_rate)} |`);
  lines.push(`| 意圖辨識準確率 | ${intent.cases} | ${intent.runs} | ${pct(intent.accuracy)} |`);
  lines.push(`| 意圖辨識：每次重複都正確的題目比例 | ${intent.cases} | ${intent.runs} | ${pct(intent.stable_case_rate)} |`);
  if (gt.failed_cases.length) {
    lines.push('', '未全數通過的標準答案題目：' + gt.failed_cases.map((c) => `${c.test_id}（${c.passed}/${c.runs}）`).join('、'));
  }
  if (intent.wrong.length) {
    lines.push('', '意圖辨識錯誤：' + intent.wrong.map((w) => `${w.test_id}（預期 ${[].concat(w.expected).join('+')}，實際 ${(w.actual || []).join('+') || '無'}）`).join('；'));
  }
  if (summary.errors.length) {
    lines.push('', '失敗的請求：' + summary.errors.map((e) => `${e.test_id}（HTTP ${e.http_status ?? '無回應'}）`).join('、'));
  }
  lines.push('');
  return lines.join('\n');
}

// ---------- SVG 圖表 ----------

function niceMax(value) {
  if (value <= 0) return 1;
  const magnitude = 10 ** Math.floor(Math.log10(value));
  const scaled = value / magnitude;
  const step = scaled <= 1 ? 1 : scaled <= 2 ? 2 : scaled <= 5 ? 5 : 10;
  return step * magnitude;
}

function legendSvg(items, x, y) {
  let cursor = x;
  return items.map((item) => {
    const width = 22 + item.name.length * 13;
    const svg = `<rect x="${cursor}" y="${y - 10}" width="12" height="12" rx="2" class="${item.cls}"/><text x="${cursor + 18}" y="${y}" class="t2">${esc(item.name)}</text>`;
    cursor += width + 14;
    return svg;
  }).join('');
}

/** 水平群組長條圖。rows: [{label, bars: [{value, cls, text}]}] */
function groupedBars({ title, rows, legend, unitFormatter }) {
  const width = 760, labelW = 130, right = 80, barH = 16, gap = 3, groupGap = 16, top = 56;
  const barsPerRow = Math.max(...rows.map((r) => r.bars.length));
  const rowH = barsPerRow * barH + (barsPerRow - 1) * gap + groupGap;
  const height = top + rows.length * rowH + 8;
  const max = niceMax(Math.max(...rows.flatMap((r) => r.bars.map((b) => b.value ?? 0))));
  const plotW = width - labelW - right;
  const body = rows.map((row, i) => {
    const y0 = top + i * rowH;
    const bars = row.bars.map((bar, j) => {
      const y = y0 + j * (barH + gap);
      const w = Math.max(0, ((bar.value ?? 0) / max) * plotW);
      const text = bar.value === null || bar.value === undefined ? '—' : unitFormatter(bar.value);
      return `<rect x="${labelW}" y="${y}" width="${w.toFixed(1)}" height="${barH}" rx="3" class="${bar.cls}"/>`
        + `<text x="${labelW + w + 6}" y="${y + 12}" class="t1">${esc(text)}</text>`;
    }).join('');
    return `<text x="${labelW - 8}" y="${y0 + barH + 2}" text-anchor="end" class="t1">${esc(row.label)}</text>${bars}`;
  }).join('');
  const axis = `<line x1="${labelW}" y1="${top - 6}" x2="${labelW}" y2="${height - 8}" class="axis"/>`;
  return `<svg viewBox="0 0 ${width} ${height}" role="img" aria-label="${esc(title)}"><text x="0" y="18" class="title">${esc(title)}</text>${legendSvg(legend, 0, 40)}${axis}${body}</svg>`;
}

function stackedBars({ title, rows, legend }) {
  const width = 760, labelW = 130, right = 80, barH = 22, groupGap = 14, top = 56;
  const rowH = barH + groupGap;
  const height = top + rows.length * rowH + 8;
  const max = niceMax(Math.max(...rows.map((r) => r.total)));
  const plotW = width - labelW - right;
  const body = rows.map((row, i) => {
    const y = top + i * rowH;
    let x = labelW;
    const segments = row.segments.map((seg) => {
      const w = (seg.value / max) * plotW;
      const rect = w > 0 ? `<rect x="${x.toFixed(1)}" y="${y}" width="${Math.max(0, w - 2).toFixed(1)}" height="${barH}" class="${seg.cls}"><title>${esc(seg.name)} ${seg.value} ms</title></rect>` : '';
      x += w;
      return rect;
    }).join('');
    return `<text x="${labelW - 8}" y="${y + 15}" text-anchor="end" class="t1">${esc(row.label)}</text>${segments}`
      + `<text x="${x + 6}" y="${y + 15}" class="t1">${sec(row.total)} 秒</text>`;
  }).join('');
  return `<svg viewBox="0 0 ${width} ${height}" role="img" aria-label="${esc(title)}"><text x="0" y="18" class="title">${esc(title)}</text>${legendSvg(legend, 0, 40)}<line x1="${labelW}" y1="${top - 6}" x2="${labelW}" y2="${height - 8}" class="axis"/>${body}</svg>`;
}

// ---------- HTML ----------

const STYLE = `
:root{color-scheme:light dark;--surface:#fff;--card:#fafafa;--text1:#191919;--text2:#666;--grid:#d8d8d8;--s1:#257de0;--s2:#f47230;--s3:#00b894;--s4:#f2a600;--sx:#b5b5b5}
@media (prefers-color-scheme:dark){:root{--surface:#191919;--card:#222;--text1:#efefef;--text2:#9c9c9c;--grid:#3a3a3a;--s1:#338ced;--s2:#e76624;--s3:#00a888;--s4:#d28e05;--sx:#6b6b6b}}
body{margin:0;padding:24px;background:var(--surface);color:var(--text1);font:14px/1.6 system-ui,"Noto Sans TC","Microsoft JhengHei",sans-serif}
main{max-width:860px;margin:0 auto}h1{font-size:22px;margin:0 0 4px}h2{font-size:17px;margin:32px 0 8px}
.meta{color:var(--text2);margin:0 0 16px}.kpis{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:10px;margin:16px 0}
.kpi{background:var(--card);border:1px solid var(--grid);border-radius:8px;padding:10px 12px}.kpi b{display:block;font-size:22px}.kpi span{color:var(--text2);font-size:12px}
svg{width:100%;height:auto;background:var(--card);border:1px solid var(--grid);border-radius:8px;padding:8px;box-sizing:border-box}
svg .title{font-size:15px;font-weight:600;fill:var(--text1)}svg .t1{font-size:12px;fill:var(--text1)}svg .t2{font-size:12px;fill:var(--text2)}svg .axis{stroke:var(--grid);stroke-width:1}
.s1{fill:var(--s1)}.s2{fill:var(--s2)}.s3{fill:var(--s3)}.s4{fill:var(--s4)}.sx{fill:var(--sx)}
table{border-collapse:collapse;width:100%;margin:8px 0;font-size:13px}th,td{border-bottom:1px solid var(--grid);padding:5px 8px;text-align:right}th:first-child,td:first-child{text-align:left}
th{color:var(--text2);font-weight:600}.note{color:var(--text2);font-size:12px}.warn{background:var(--card);border-left:4px solid var(--s4);padding:8px 12px;border-radius:4px}`;

function tableHtml(headers, rows) {
  return `<table><thead><tr>${headers.map((h) => `<th>${esc(h)}</th>`).join('')}</tr></thead><tbody>${rows.map((r) => `<tr>${r.map((c) => `<td>${esc(c)}</td>`).join('')}</tr>`).join('')}</tbody></table>`;
}

export function renderHtml(summary) {
  const { meta, overall, ground_truth: gt, intent } = summary;
  const groups = allGroups(summary);
  const latencyChart = groupedBars({
    title: '回應時間 P50 與 P95（秒，用戶端量測）',
    legend: [{ name: 'P50', cls: 's1' }, { name: 'P95', cls: 's2' }],
    unitFormatter: (ms) => `${sec(ms)} s`,
    rows: groups.map(([key, g]) => ({
      label: key === 'ALL' ? `全部 (n=${g.n})` : `${g.label} (n=${g.n})`,
      bars: [{ value: g.latency_ms.p50, cls: 's1' }, { value: g.latency_ms.p95, cls: 's2' }],
    })),
  });
  const callsChart = meta.metrics_available ? groupedBars({
    title: '每次問答平均 Gemini 呼叫次數',
    legend: [{ name: '平均', cls: 's1' }, { name: '最多', cls: 's4' }],
    unitFormatter: (v) => v.toFixed(Number.isInteger(v) ? 0 : 2),
    rows: groups.map(([key, g]) => ({
      label: key === 'ALL' ? '全部' : g.label,
      bars: [{ value: g.gemini_calls_mean, cls: 's1' }, { value: g.gemini_calls_max, cls: 's4' }],
    })),
  }) : '';
  const stageChart = meta.metrics_available ? stackedBars({
    title: '伺服器端各階段平均耗時',
    legend: [...STAGES.map((s) => ({ name: STAGE_LABELS[s], cls: STAGE_CLASS[s] })), { name: STAGE_LABELS.other, cls: 'sx' }],
    rows: groups.filter(([, g]) => g.stages_mean_ms).map(([key, g]) => {
      const keys = [...STAGES, 'other'];
      return {
        label: key === 'ALL' ? '全部' : g.label,
        total: g.server_ms_mean,
        segments: keys.map((k) => ({ name: STAGE_LABELS[k], value: g.stages_mean_ms[k], cls: STAGE_CLASS[k] })),
      };
    }),
  }) : '';
  const accuracyChart = groupedBars({
    title: '檢索命中率與意圖準確率（%）',
    legend: [{ name: '百分比', cls: 's3' }],
    unitFormatter: (v) => `${v.toFixed(1)}%`,
    rows: [
      { label: '引用全部預期來源', bars: [{ value: gt.hit_all_rate, cls: 's3' }] },
      { label: '引用至少一個來源', bars: [{ value: gt.hit_any_rate, cls: 's3' }] },
      { label: '意圖辨識準確率', bars: [{ value: intent.accuracy, cls: 's3' }] },
    ],
  });

  const latencyTable = tableHtml(['類別', '樣本數', 'P50 (秒)', 'P95 (秒)', '最大 (秒)', '平均 Gemini 呼叫', '最多'],
    groups.map(([key, g]) => [key === 'ALL' ? '全部' : `${g.label} (${key})`, g.n, sec(g.latency_ms.p50), sec(g.latency_ms.p95),
      sec(g.latency_ms.max), num(g.gemini_calls_mean, 2), g.gemini_calls_max ?? '—']));
  const stageTable = meta.metrics_available ? tableHtml(['類別', ...STAGES.map((s) => STAGE_LABELS[s]), '其他', '合計 (ms)'],
    groups.filter(([, g]) => g.stages_mean_ms).map(([key, g]) => [key === 'ALL' ? '全部' : g.label,
      ...STAGES.map((s) => g.stages_mean_ms[s]), g.stages_mean_ms.other, g.server_ms_mean])) : '';

  return `<!doctype html><html lang="zh-Hant"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>評測報告 ${esc(meta.generated_at.slice(0, 10))}</title><style>${STYLE}</style></head><body><main>
<h1>AI-SDLC Chatbot 評測報告</h1>
<p class="meta">${esc(meta.generated_at)}・後端 ${esc(meta.base_url)}・模型標記 ${esc(meta.label)}・每題重複 ${meta.repeat} 次・間隔 ${meta.delay_ms} ms</p>
${meta.metrics_available ? '' : '<p class="warn">後端未開啟 <code>APP_EVAL_METRICS_ENABLED=true</code>：沒有 Gemini 呼叫次數與分段耗時，只有用戶端量到的延遲。</p>'}
<div class="kpis">
<div class="kpi"><b>${sec(overall.latency_ms.p50)} s</b><span>P50 回應時間（n=${overall.n}）</span></div>
<div class="kpi"><b>${sec(overall.latency_ms.p95)} s</b><span>P95 回應時間</span></div>
<div class="kpi"><b>${num(overall.gemini_calls_mean, 2)}</b><span>平均 Gemini 呼叫／問答</span></div>
<div class="kpi"><b>${pct(gt.hit_all_rate)}</b><span>引用全部預期來源</span></div>
<div class="kpi"><b>${pct(intent.accuracy)}</b><span>意圖辨識準確率</span></div>
</div>
<h2>回應時間</h2>${latencyChart}${latencyTable}
${callsChart ? `<h2>Gemini 呼叫次數</h2>${callsChart}` : ''}
${stageChart ? `<h2>時間花在哪裡</h2>${stageChart}${stageTable}` : ''}
${summary.diagnostics && summary.diagnostics.observed_runs > 0 ? `<h2>Gemini 結束原因與 token</h2><p class="note">觀察到 ${summary.diagnostics.observed_runs} 次有 Gemini 回答的請求；結束原因：${esc(Object.entries(summary.diagnostics.finish_reasons).map(([k, v]) => `${k}=${v}`).join('、'))}。輸出 token 平均 ${summary.diagnostics.completion_tokens_mean ?? '—'}、最大 ${summary.diagnostics.completion_tokens_max ?? '—'}；思考 token（估算）平均 ${summary.diagnostics.thinking_tokens_mean_estimate ?? '—'}、最大 ${summary.diagnostics.thinking_tokens_max_estimate ?? '—'}。${summary.diagnostics.non_stop.length ? `<br>非自然結束：${esc(summary.diagnostics.non_stop.map((r) => `${r.test_id}#${r.attempt}（${r.reason}）`).join('、'))}` : ''}</p>` : ''}
<h2>檢索與意圖準確率</h2>${accuracyChart}
${tableHtml(['項目', '題數', '請求數', '結果'], [
    ['標準答案：引用全部預期來源', gt.cases, gt.runs, pct(gt.hit_all_rate)],
    ['標準答案：至少引用一個預期來源', gt.cases, gt.runs, pct(gt.hit_any_rate)],
    ['標準答案：每次重複都通過的題目比例', gt.cases, gt.runs, pct(gt.stable_case_rate)],
    ['意圖辨識準確率', intent.cases, intent.runs, pct(intent.accuracy)],
    ['意圖辨識：每次重複都正確的題目比例', intent.cases, intent.runs, pct(intent.stable_case_rate)]])}
<h2>說明</h2>
<p class="note">・時間是用戶端從送出到收到完整回應的時間，含網路與 Gemini；P95 在樣本數少於 20 時接近最大值，只能當參考。<br>
・Gemini 呼叫次數是應用層的呼叫：意圖分類、重排、回答、一般對話、交接建議，加上每次向量檢索的 Embedding；不含 tool-calling 在單次回答內部多出的往返。<br>
・「引用預期來源」是檢查回答的來源清單或內文是否含標準答案指定的文件／日報編號；它衡量檢索與引用，不評斷答案內容是否正確（內容仍需人工審閱）。<br>
・被安全攔截或權限拒絕的請求不會呼叫 Gemini，單獨列為一個類別，避免拉低其他類別的時間。</p>
</main></body></html>`;
}
