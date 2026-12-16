// 離線分析評測結果的檢索品質（不呼叫模型、不用額度）。
// 用法：node scripts/eval/retrieval-quality.mjs <評測.json> [更多.json ...] [--only TC-001,TC-002] [--testset 路徑] [--out 輸出.md]
// --only 只算指定題目，用來比較「只重跑部分題目」的結果與完整評測的同一批題目。
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { analyzeRetrieval, renderRetrievalMarkdown } from './lib/retrieval-quality.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const DEFAULT_TESTSET = path.resolve(here, '../../src/main/resources/Data/ground_truth_testset.json');

export function parseArgs(argv) {
  const args = { files: [], testset: DEFAULT_TESTSET, out: null, only: null };
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === '--testset') args.testset = argv[++i];
    else if (argv[i] === '--out') args.out = argv[++i];
    else if (argv[i] === '--only') args.only = new Set(argv[++i].split(',').map((x) => x.trim()).filter(Boolean));
    else args.files.push(argv[i]);
  }
  return args;
}

export async function main(argv = process.argv.slice(2)) {
  const args = parseArgs(argv);
  if (args.files.length === 0) throw new Error('請提供至少一份評測 .json');
  const testset = JSON.parse(await readFile(args.testset, 'utf8'));
  const cases = Array.isArray(testset) ? testset : Object.values(testset).find(Array.isArray) || [];
  const analyses = [];
  const names = [];
  for (const file of args.files) {
    const report = JSON.parse(await readFile(file, 'utf8'));
    analyses.push(analyzeRetrieval(report, cases, args.only));
    names.push(analyses.at(-1).label ? `${analyses.at(-1).label}（${path.basename(file, '.json')}）` : path.basename(file, '.json'));
  }
  const markdown = renderRetrievalMarkdown(analyses, names);
  if (args.out) {
    await mkdir(path.dirname(path.resolve(args.out)), { recursive: true });
    await writeFile(args.out, markdown, 'utf8');
  } else {
    process.stdout.write(markdown);
  }
  return analyses;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main().catch((error) => {
    console.error(error.message);
    process.exit(1);
  });
}
