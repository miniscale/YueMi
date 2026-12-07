import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { pathToFileURL } from 'node:url'

const require = createRequire(new URL('../package.json', import.meta.url))
const { parse, compileScript } = require('vue/compiler-sfc')
const { transpileModule, ModuleKind } = require('typescript')
const { createSSRApp } = require('vue')
const { renderToString } = require('vue/server-renderer')
const uri = code => `data:text/javascript;base64,${Buffer.from(code).toString('base64')}`
const transpile = code => transpileModule(code, { compilerOptions: { module: ModuleKind.ESNext } }).outputText
const markerModule = uri(transpile(readFileSync(new URL('../src/utils/chapterMarkers.ts', import.meta.url), 'utf8')))
const { descriptor } = parse(readFileSync(new URL('../src/components/CatalogItem.vue', import.meta.url), 'utf8'))
const compiled = compileScript(descriptor, { id: 'catalog', inlineTemplate: true })
const code = transpile("import { computed } from 'vue'\n" + compiled.content)
  .replace(/from (['"])vue\1/g, `from ${JSON.stringify(pathToFileURL(require.resolve('vue')).href)}`)
  .replace("from '@/utils/chapterMarkers'", `from ${JSON.stringify(markerModule)}`)
  .replace(/import (imageIcon|videoIcon) from '[^']+\.svg';?/g, 'const $1 = "$1.svg";')
const Catalog = (await import(uri(code))).default
const chapter = { title: '章节标题', index: 1, url: 'chapter:1', variable: JSON.stringify({ 'legado.toc.hasImage': 'true', 'legado.toc.hasVideo': 'true', 'legado.toc.chapterBadge': '番外<script>内容</script>' }) }
const render = source => renderToString(createSSRApp(Catalog, { index: 0, source, currentChapterIndex: 1, gotoChapter() {} }))

test('single and paired catalog items render accessible icons and escaped badge text', async () => {
  for (const source of [chapter, { index: 0, catas: [chapter, { ...chapter, index: 2, url: 'chapter:2', variable: '' }] }]) {
    const html = await render(source)
    assert.match(html, /alt="含图片"/)
    assert.match(html, /alt="视频或彩蛋"/)
    assert.match(html, /番外&lt;script&gt;内容&lt;\/script&gt;/)
    assert.doesNotMatch(html, /<script>/)
    assert.equal((html.match(/class="chapter-markers"/g) || []).length, 1)
    assert.match(html, /cata-text selected/)
  }
})

test('volumes and invalid legacy variables render titles without markers', async () => {
  for (const item of [{ ...chapter, isVolume: true }, { ...chapter, variable: 'invalid' }]) {
    const html = await render(item)
    assert.match(html, /章节标题/)
    assert.doesNotMatch(html, /class="chapter-markers"/)
  }
})
