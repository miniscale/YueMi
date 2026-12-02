import assert from 'node:assert/strict';
import {readFileSync, readdirSync} from 'node:fs';
import {test} from 'node:test';

const sourceRoot = new URL('../app/src/main/java/', import.meta.url);
const expected = new Map([
    ['io/legado/app/ui/login/WebViewLoginFragment.kt', 1],
    ['io/legado/app/ui/widget/dialog/BottomWebViewDialog.kt', 1],
    ['io/legado/app/ui/rss/read/ReadRssActivity.kt', 1],
    ['io/legado/app/ui/browser/WebViewActivity.kt', 1],
    ['io/legado/app/help/http/BackstageWebView.kt', 2],
    ['io/legado/app/ui/book/read/ReadWebSearchPanel.kt', 1],
]);

function scan(directory, prefix = '') {
    const handlers = [];
    for (const entry of readdirSync(directory, {withFileTypes: true})) {
        const path = prefix + entry.name;
        if (entry.isDirectory()) {
            handlers.push(...scan(new URL(entry.name + '/', directory), path + '/'));
        } else if (entry.isFile() && entry.name.endsWith('.kt')) {
            const source = readFileSync(new URL(entry.name, directory), 'utf8');
            const signature = /override\s+fun\s+onReceivedSslError\s*\([^)]*\)\s*\{/g;
            for (const match of source.matchAll(signature)) {
                // Source guard, not a Kotlin parser: these callbacks contain only simple blocks.
                const start = match.index + match[0].length;
                let end = start;
                let depth = 1;
                while (depth && end < source.length) {
                    if (source[end] === '{') depth++;
                    if (source[end] === '}') depth--;
                    end++;
                }
                assert.equal(depth, 0, `${path}: unclosed SSL callback`);
                handlers.push({path, body: source.slice(start, end - 1)});
            }
        }
    }
    return handlers;
}

const handlers = scan(sourceRoot);
for (const [path, count] of expected) {
    test(`${path}: all ${count} SSL callbacks fail closed with feedback`, () => {
        const found = handlers.filter((handler) => handler.path === path);
        assert.equal(found.length, count);
        for (const {body} of found) {
            assert.match(body, /^\s*handler\?\.cancel\(\)/, 'cancel must precede feedback');
            assert.doesNotMatch(body, /\.proceed\s*\(/, 'certificate errors must never proceed');
            if (path.endsWith('/BackstageWebView.kt')) {
                assert.match(body, /mHandler\.removeCallbacksAndMessages\(null\)/);
                assert.match(body, /destroy\(\)/);
                assert.match(body, /callback\?\.onError\(/);
            } else {
                assert.match(body, /(?:snackbar|toastOnUi)\(/, 'show existing UI error feedback');
                assert.match(body, /R\.string\.error_load_msg/);
            }
        }
        if (path.endsWith('/WebViewLoginFragment.kt')) {
            assert.match(found[0].body, /checking = false/);
        }
    });
}

test('every Kotlin WebView SSL callback is covered by this regression scan', () => {
    assert.equal(handlers.length, [...expected.values()].reduce((sum, count) => sum + count, 0));
    assert.ok(handlers.every(({path}) => expected.has(path)));
});
