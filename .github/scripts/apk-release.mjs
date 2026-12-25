// 每次运行只操作自己创建的草稿，矩阵任务不按可变标签寻找上传目标。
import assert from 'node:assert/strict';
import { appendFileSync, createReadStream, createWriteStream, lstatSync, mkdirSync, openAsBlob, readdirSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { join } from 'node:path';
import { pipeline } from 'node:stream/promises';

const [command, dir, variant] = process.argv.slice(2);
const { GH_TOKEN, GITHUB_REPOSITORY, GITHUB_SHA, GITHUB_RUN_ID, GITHUB_RUN_ATTEMPT, GITHUB_OUTPUT, RELEASE_ID, VERSION, TAG, TITLE, NOTES } = process.env;
const api = `https://api.github.com/repos/${GITHUB_REPOSITORY}`;
const staging = `apk-staging-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}`;
const release = `${api}/releases/${RELEASE_ID}`;
const labels = { release: 'beta', releaseS: 'plus', releaseLegacy: 'compat', debug: 'z_debug' };
const suffix = { release: '_release', releaseS: '_releaseS', releaseLegacy: '_legacy', debug: '' };
const prefix = key => `legado_${labels[key]}_${VERSION}${suffix[key]}_`;
const valid = (name, key) => name.startsWith(prefix(key)) && /^(arm64-v8a|armeabi-v7a|universal)\.apk$/.test(name.slice(prefix(key).length));
assert(GH_TOKEN && /^\d+\.\d+\.\d+$/.test(VERSION));

async function request(url, method = 'GET', data, binary = false) {
  const headers = { Authorization: `Bearer ${GH_TOKEN}`, Accept: binary ? 'application/octet-stream' : 'application/vnd.github+json' };
  if (data) headers['Content-Type'] = data instanceof Blob ? 'application/octet-stream' : 'application/json';
  const response = await fetch(url, { method, headers, body: data instanceof Blob ? data : JSON.stringify(data), signal: AbortSignal.timeout(300000) });
  if (!response.ok) throw new Error(`${method} ${new URL(url).pathname}: HTTP ${response.status}`);
  return binary ? response.body : response.status === 204 ? null : response.json();
}

async function digest(path) {
  const hash = createHash('sha256');
  for await (const chunk of createReadStream(path)) hash.update(chunk);
  return `sha256:${hash.digest('hex')}`;
}

if (command === 'create') {
  const draft = await request(`${api}/releases`, 'POST', { tag_name: staging, target_commitish: GITHUB_SHA, draft: true });
  assert(Number.isSafeInteger(draft.id) && draft.draft && draft.tag_name === staging);
  appendFileSync(GITHUB_OUTPUT, `id=${draft.id}\n`);
} else {
  assert(/^[1-9]\d*$/.test(RELEASE_ID));
  const info = await request(release);
  assert.equal(String(info.id), RELEASE_ID);
  if (command === 'download') {
    assert(!info.draft && info.target_commitish === GITHUB_SHA);
    mkdirSync(dir, { recursive: true });
    const assets = info.assets.filter(a => !variant || valid(a.name, variant));
    assert(assets.length > 0);
    for (const asset of assets) {
      assert(Object.keys(labels).some(key => valid(asset.name, key)) && Number.isSafeInteger(asset.id));
      const path = join(dir, asset.name);
      const body = await request(`${api}/releases/assets/${asset.id}`, 'GET', undefined, true);
      await pipeline(body, createWriteStream(path, { flags: 'wx' }));
      assert.equal(await digest(path), asset.digest);
    }
  } else {
    assert(info.draft && info.tag_name === staging && info.target_commitish === GITHUB_SHA);
    if (command === 'upload') {
      assert(Object.hasOwn(labels, variant));
      const files = readdirSync(dir).filter(name => name.endsWith('.apk'));
      assert(files.length > 0, '未找到 APK');
      for (const file of files) {
        const path = join(dir, file);
        const stat = lstatSync(path);
        assert(stat.isFile() && stat.size > 0);
        const abi = file.match(/_(arm64-v8a|armeabi-v7a|universal)\.apk$/)?.[1] ?? 'universal';
        const name = `${prefix(variant)}${abi}.apk`;
        const url = `https://uploads.github.com/repos/${GITHUB_REPOSITORY}/releases/${RELEASE_ID}/assets?name=${name}`;
        const asset = await request(url, 'POST', await openAsBlob(path));
        assert(asset.state === 'uploaded' && asset.name === name && asset.size === stat.size);
        assert.equal(asset.digest, await digest(path));
        console.log(name, asset.digest);
      }
    } else if (command === 'publish') {
      assert(['test', 'release'].includes(dir));
      const expected = dir === 'test' ? Object.keys(labels) : ['release', 'releaseS', 'releaseLegacy'];
      assert(expected.every(key => info.assets.some(a => valid(a.name, key))), '缺少构建变体');
      assert(info.assets.every(a => expected.some(key => valid(a.name, key)) && a.state === 'uploaded' && a.size > 0 && /^sha256:[a-f0-9]{64}$/.test(a.digest)));
      assert(TAG === VERSION || TAG === `beta-${VERSION}`);
      // 拒绝把新附件发布到其他提交的旧标签。
      const refs = await request(`${api}/git/matching-refs/tags/${TAG}`);
      assert(!refs.some(ref => ref.ref === `refs/tags/${TAG}`), '发布标签已存在，请使用新版本号');
      const result = await request(release, 'PATCH', { tag_name: TAG, target_commitish: GITHUB_SHA, name: TITLE, body: NOTES, prerelease: TAG !== VERSION, draft: false });
      assert(!result.draft && result.tag_name === TAG);
    } else {
      assert.equal(command, 'discard');
      await request(release, 'DELETE');
    }
  }
}
