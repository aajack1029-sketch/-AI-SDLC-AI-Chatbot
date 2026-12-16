// 檢索品質分析的自動測試。執行：node --test demo/scripts/eval/
import assert from 'node:assert/strict';
import test from 'node:test';
import { analyzeRetrieval, canonicalId, isScorable, renderRetrievalMarkdown, scoreRun } from './lib/retrieval-quality.mjs';

const single = { test_id: 'TC-100', category: 'A', query: 'q1', expected_source: ['R1'] };
const double = { test_id: 'TC-101', category: 'B', query: 'q2', expected_source: ['R1', 'R2'] };
const ref = (...ids) => ids.map((reference) => ({ label: '同仁日報', reference }));

test('scoreRun：完全吻合、多引用、漏引用、沒有來源', () => {
  assert.deepEqual(
    { ...scoreRun(single, { references: ref('R1') }) },
    { precision: 1, recall: 1, f1: 1, cited: 1, extra: 0, exact: true, noSources: false });
  const extra = scoreRun(single, { references: ref('R1', 'X') });
  assert.equal(extra.precision, 0.5);
  assert.equal(extra.recall, 1);
  assert.equal(extra.extra, 1);
  assert.equal(extra.exact, false);
  const missing = scoreRun(double, { references: ref('R1') });
  assert.equal(missing.precision, 1);
  assert.equal(missing.recall, 0.5);
  const none = scoreRun(single, { references: [] });
  assert.equal(none.precision, 0);
  assert.equal(none.recall, 0);
  assert.equal(none.noSources, true);
});

test('scoreRun：重複引用同一來源只算一次', () => {
  const s = scoreRun(single, { references: ref('R1', 'R1') });
  assert.equal(s.cited, 1);
  assert.equal(s.exact, true);
});

test('isScorable：略過沒有標準來源與特殊驗證題', () => {
  assert.equal(isScorable(single), true);
  assert.equal(isScorable({ test_id: 'TC-200', expected_source: [] }), false);
  assert.equal(isScorable({ test_id: 'TC-022', expected_source: ['X'] }), false); // 有 override
  assert.equal(isScorable({ test_id: 'TC-005', expected_source: ['X'] }), false); // 被跳過
});

test('analyzeRetrieval：只算 ground_truth，彙整整體、題型與逐題', () => {
  const report = {
    summary: { meta: { label: 't' } },
    runs: [
      { suite: 'ground_truth', test_id: 'TC-100', references: ref('R1') },
      { suite: 'ground_truth', test_id: 'TC-100', references: ref('R1', 'X') },
      { suite: 'ground_truth', test_id: 'TC-101', references: ref('R1') },
      { suite: 'intent', test_id: 'INT-001', references: [] },
      { suite: 'ground_truth', test_id: 'TC-999', references: ref('R1') },
    ],
  };
  const a = analyzeRetrieval(report, [single, double]);
  assert.equal(a.label, 't');
  assert.equal(a.overall.runs, 3);
  assert.equal(a.overall.exact_rate, 0.333);
  assert.equal(a.overall.extra_source_rate, 0.333);
  assert.equal(a.categories.length, 2);
  const tc100 = a.cases.find((c) => c.test_id === 'TC-100');
  assert.equal(tc100.runs, 2);
  assert.equal(tc100.precision, 0.75);
  assert.equal(tc100.recall, 1);
});

test('renderRetrievalMarkdown：多份結果並排，列出沒有每次吻合的題目', () => {
  const report = { runs: [{ suite: 'ground_truth', test_id: 'TC-100', references: ref('X') }] };
  const a = analyzeRetrieval(report, [single]);
  const md = renderRetrievalMarkdown([a, a], ['甲', '乙']);
  assert.match(md, /\| 甲 \| 1 \| 0% \| 0%/);
  assert.match(md, /\| 乙 \|/);
  assert.match(md, /TC-100/);
});

test('canonicalId：文件來源取括號內編號，日報編號維持原樣', () => {
  assert.equal(canonicalId('X 專案測試機環境配置與部署 SOP (DOC-ENV-TEST-SERVER-001)'), 'DOC-ENV-TEST-SERVER-001');
  assert.equal(canonicalId('REP-SC-20261118-04'), 'REP-SC-20261118-04');
  assert.equal(canonicalId(null), '');
  const doc = { test_id: 'TC-300', category: 'D', query: 'q', expected_source: ['DOC-A-1'] };
  assert.equal(scoreRun(doc, { references: [{ reference: '某文件 (DOC-A-1)' }] }).exact, true);
});

test('analyzeRetrieval：only 只算指定題目', () => {
  const report = { runs: [
    { suite: 'ground_truth', test_id: 'TC-100', references: ref('R1') },
    { suite: 'ground_truth', test_id: 'TC-101', references: ref('X') },
  ] };
  const a = analyzeRetrieval(report, [single, double], new Set(['TC-100']));
  assert.equal(a.overall.runs, 1);
  assert.equal(a.overall.exact_rate, 1);
});
