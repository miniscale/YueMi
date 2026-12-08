// 直接抽取 Activity 内的脚本，在真实 Edge DOM 中验证原文保真。
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../../..');
const source = fs.readFileSync(path.join(root, 'app/src/main/java/io/legado/app/ui/rss/read/ReadRssActivity.kt'), 'utf8');
const search = source.match(/val js = """([\s\S]*?)"""\.trimIndent\(\)/)[1].replaceAll("${'$'}", '$');
const clear = source.match(/private val clearHighlightJs = """([\s\S]*?)"""\.trimIndent\(\)/)[1];
const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'legado-rss-dom-'));
try {
  const script = `const original = document.body.textContent;
  const results = [];
  function check(query, expected) {
    const count = eval(${JSON.stringify(search)}.replace('$escaped', query));
    results.push({query, count, expected, unchanged: document.body.textContent === original});
  }
  check('hello', 3); check('amp', 1); check('missing', 0); check('hello', 3);
  eval(${JSON.stringify(clear)});
  const clean = document.body.textContent === original && document.querySelectorAll('.legado-hl').length === 0;
  const parsedTag = document.querySelector('#article b') !== null;
  document.body.textContent = JSON.stringify({results, clean, parsedTag});`;
  const html = '<!doctype html><body><div id="article"><p>&lt;b&gt;hello&lt;/b&gt; &amp;amp; hello</p><p>Hello &lt;img src=x onerror=bad&gt;</p></div><script>' + script + '</script>';
  const file = path.join(temp, 'test.html');
  fs.writeFileSync(file, html);
  const edge = process.env.EDGE_PATH || 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe';
  const run = spawnSync(edge, ['--headless', '--disable-gpu', '--no-first-run', '--no-default-browser-check', '--user-data-dir=' + path.join(temp, 'profile'), '--dump-dom', 'file:///' + file.replaceAll('\\', '/')], { encoding: 'utf8', timeout: 30000 });
  assert.equal(run.status, 0, run.stderr);
  const body = run.stdout.match(/<body>([\s\S]*)<\/body>/)[1];
  const data = JSON.parse(body.replaceAll('&amp;', '&').replaceAll('&lt;', '<').replaceAll('&gt;', '>'));
  console.log(JSON.stringify(data));
  for (const result of data.results) {
    assert.equal(result.unchanged, true, 'search changed original text: ' + result.query);
    assert.equal(result.count, result.expected);
  }
  assert.equal(data.clean, true, 'clearing must restore exact text');
  assert.equal(data.parsedTag, false, 'escaped markup must remain text');
  console.log('PASS RSS real DOM: escaped markup/entities, repeated search, no match, clear');
} finally {
  fs.rmSync(temp, {recursive: true, force: true, maxRetries: 10, retryDelay: 100});
}
