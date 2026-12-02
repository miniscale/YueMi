import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {test} from 'node:test';
import vm from 'node:vm';

const main = readFileSync(new URL('../app/src/main/assets/web/help/js/main.js', import.meta.url), 'utf8');
const flush = () => new Promise((resolve) => setImmediate(resolve));

function start(hash = '#appHelp', parse = (text) => text) {
    const events = {};
    const requests = [];
    const parsed = [];
    const nodes = [];
    const viewer = {
        html: '',
        get innerHTML() { return this.html; },
        set innerHTML(value) {
            this.html = value;
            nodes.length = 0;
            for (const match of value.matchAll(/<a href="([^"]*)">([^<]*)<\/a>|<h[1-6](?: id="([^"]*)")?>([^<]*)<\/h[1-6]>/g)) {
                const attrs = {href: match[1]};
                nodes.push({
                    tagName: match[1] === undefined ? 'H2' : 'A',
                    id: match[3] || '', textContent: match[4] || match[2], scrolled: false,
                    getAttribute: (name) => attrs[name],
                    setAttribute: (name, value) => { attrs[name] = value; },
                    scrollIntoView() { this.scrolled = true; },
                });
            }
        },
        set textContent(value) { this.innerHTML = value; },
        querySelectorAll(selector) {
            return nodes.filter((node) => selector.includes('a[') ? node.tagName === 'A' : node.tagName !== 'A');
        },
        contains: (node) => nodes.includes(node),
    };
    const location = {hash};
    const document = {getElementById: (id) => id === 'mdviewer' ? viewer : nodes.find((node) => node.id === id)};
    const require = (_deps, callback) => callback(
        {use() {}, parse(text) { parsed.push(text); return parse(text); }},
        {markedHighlight: () => ({})},
        {getLanguage: () => true, highlight: (value) => ({value})},
    );
    require.config = () => {};
    vm.runInNewContext(main, {
        require, location, document,
        window: {addEventListener: (name, callback) => { events[name] = callback; }, scrollTo() {}},
        fetch: (url) => new Promise((resolve, reject) => requests.push({url, resolve, reject})),
    });
    return {
        requests, parsed, nodes, viewer, location,
        async navigate(hash) { location.hash = hash; events.hashchange?.(); await flush(); },
        async respond(index, text, ok = true) {
            requests[index].resolve({ok, status: ok ? 200 : 404, text: async () => text});
            await flush();
        },
    };
}

test('initial source document, Chinese ids and blank hash', async () => {
    const page = start('#SourceMBookHelp');
    assert.equal(page.requests[0].url, '/help/md/SourceMBookHelp.md');
    const chinese = start('#' + encodeURIComponent('书源字段规则类型'));
    assert.equal(chinese.requests[0].url, '/help/md/' + encodeURIComponent('书源字段规则类型') + '.md');
    assert.equal(start('').requests.length, 0);
});

test('standard Markdown links navigate locally; external links retain their URLs', async () => {
    const page = start();
    await page.respond(0, '<a href="ruleHelp.md">rules</a><a href="./书源字段规则类型.md#权限管理">中文</a><a href="https://example.org/foo.md">external</a><a href="//example.org/foo.md">external</a><a href="mailto:a@example.org">email</a>');
    assert.equal(page.nodes[0].getAttribute('href'), '#ruleHelp');
    assert.equal(page.nodes[1].getAttribute('href'), '#' + encodeURIComponent('书源字段规则类型') + '#' + encodeURIComponent('权限管理'));
    assert.equal(page.nodes[2].getAttribute('href'), 'https://example.org/foo.md');
    assert.equal(page.nodes[3].getAttribute('href'), '//example.org/foo.md');
    assert.equal(page.nodes[4].getAttribute('href'), 'mailto:a@example.org');
    await page.navigate(page.nodes[0].getAttribute('href'));
    assert.equal(page.requests[1]?.url, '/help/md/ruleHelp.md');
    await page.respond(1, 'next document');
    assert.equal(page.viewer.innerHTML, 'next document');
    await page.navigate('#appHelp');
    assert.equal(page.requests[2]?.url, '/help/md/appHelp.md');
});

test('heading links stay in the current document and cross-document fragments scroll', async () => {
    const page = start();
    await page.respond(0, '<h2>权限管理</h2><a href="#权限管理">heading</a>');
    assert.equal(page.nodes[1].getAttribute('href'), '#appHelp#' + encodeURIComponent('权限管理'));
    await page.navigate(page.nodes[1].getAttribute('href'));
    assert.equal(page.requests.length, 1);
    assert.equal(page.nodes[0].scrolled, true);
    await page.navigate('#ruleHelp#' + encodeURIComponent('规则'));
    assert.equal(page.requests[1]?.url, '/help/md/ruleHelp.md');
    await page.respond(1, '<h2>规则</h2>');
    assert.equal(page.nodes[0].scrolled, true);
});

test('bundled Marked keeps native Markdown links and renders navigable help links', async () => {
    const context = {};
    vm.runInNewContext(readFileSync(new URL('../app/src/main/assets/web/help/js/marked.min.js', import.meta.url), 'utf8'), context);
    const markdown = '## 权限管理\n\n[规则](ruleHelp.md) [标题](#权限管理)';
    const page = start('#SourceMBookHelp', context.marked.parse);
    await page.respond(0, markdown);
    assert.equal(page.nodes[1].getAttribute('href'), '#ruleHelp');
    assert.equal(page.nodes[2].getAttribute('href'), '#SourceMBookHelp#' + encodeURIComponent('权限管理'));
    await page.navigate(page.nodes[2].getAttribute('href'));
    assert.equal(page.requests.length, 1);
    assert.equal(page.nodes[0].scrolled, true);
    assert.match(context.marked.parse(markdown), /href="ruleHelp\.md"/);
});

test('hash navigation loads even when the initial hash is blank', async () => {
    const page = start('');
    await page.navigate('#jsHelp');
    assert.equal(page.requests[0]?.url, '/help/md/jsHelp.md');
});

test('404 and network failures are handled without parsing an error body', async () => {
    const page = start();
    await page.respond(0, '<h1>404 body</h1>', false);
    assert.deepEqual(page.parsed, []);
    assert.match(page.viewer.innerHTML, /加载失败/);
    await page.navigate('#jsHelp');
    page.requests[1].reject(new Error('offline'));
    await flush();
    assert.match(page.viewer.innerHTML, /加载失败/);
});

test('late successes and failures cannot overwrite the latest document', async () => {
    const page = start();
    await page.navigate('#jsHelp');
    assert.equal(page.requests.length, 2);
    await page.respond(1, 'new document');
    await page.respond(0, 'old document');
    assert.equal(page.viewer.innerHTML, 'new document');
    await page.navigate('#slow');
    await page.navigate('#latest');
    await page.respond(3, 'latest document');
    page.requests[2].reject(new Error('late failure'));
    await flush();
    assert.equal(page.viewer.innerHTML, 'latest document');
});

test('invalid hashes cannot fetch outside help/md or render an obsolete response', async () => {
    for (const hash of ['#../secret', '#%2e%2e%2fsecret', '#a%5Cb', '#https://example.org', '#bad%ZZ']) {
        assert.equal(start(hash).requests.length, 0, hash);
    }
    const page = start();
    await page.navigate('');
    await page.respond(0, 'obsolete document');
    assert.notEqual(page.viewer.innerHTML, 'obsolete document');
});
