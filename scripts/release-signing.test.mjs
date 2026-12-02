import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

const read = (path) => readFileSync(new URL('../' + path, import.meta.url), 'utf8');
const gradle = read('app/build.gradle');
const required = ['RELEASE_STORE_FILE', 'RELEASE_KEY_ALIAS', 'RELEASE_STORE_PASSWORD', 'RELEASE_KEY_PASSWORD'];

 test('release signing has no bundled key or credential defaults', () => {
    assert.equal(gradle.includes('bundledReleaseStoreFile'), false);
    assert.equal(gradle.includes('gedoor_legado'), false);
    assert.equal(gradle.includes('.github/workflows/legado.jks'), false);
    for (const key of required) assert.ok(gradle.includes('"' + key + '"'));
    assert.ok(gradle.includes('missingReleaseSigning.isEmpty()'));
    assert.ok(gradle.includes('signingConfig = signingConfigs.myConfig'));
});

test('release packaging task graph blocks incomplete signing before execution', () => {
    const guard = gradle.slice(gradle.indexOf('gradle.taskGraph.whenReady'));
    assert.ok(guard.includes('graph.allTasks.any'));
    assert.ok(guard.includes('it.project == appProject'));
    assert.ok(guard.includes('it.name ==~ /(?i)(assemble|bundle|package|install|publish).*release(bundle)?/'));
    assert.ok(guard.includes('if (!releaseSigningReady)'));
    assert.ok(guard.includes('throw new GradleException'));
    assert.ok(guard.includes('resolvedReleaseStoreFile.isFile()'));

    const packagingTask = /^(assemble|bundle|package|install|publish).*release(bundle)?$/i;
    for (const flavor of ['AppMax', 'AppS', 'AppLegacy']) {
        for (const prefix of ['assemble', 'bundle', 'package', 'install']) {
            assert.equal(packagingTask.test(prefix + flavor + 'Release'), true);
        }
        assert.equal(packagingTask.test('package' + flavor + 'ReleaseBundle'), true);
        assert.equal(packagingTask.test('test' + flavor + 'ReleaseUnitTest'), false);
        assert.equal(packagingTask.test('assemble' + flavor + 'Debug'), false);
    }
    assert.equal(packagingTask.test('help'), false);
});

test('debug uses Android local signing without release credentials', () => {
    const debug = gradle.slice(gradle.indexOf('        debug {'), gradle.indexOf('// ABI'));
    assert.equal(debug.includes('signingConfig'), false);
    assert.equal(debug.includes('resolvedRelease'), false);
});

for (const workflow of ['release.yml', 'test.yml']) {
    test(workflow + ' passes protected signing inputs and cleans temporary keystore', () => {
        const source = read('.github/workflows/' + workflow);
        assert.equal(source.includes('gedoor_legado'), false);
        assert.equal(source.includes('.github/workflows/legado.jks'), false);
        assert.ok(source.includes('RELEASE_KEYSTORE_BASE64: ${{ secrets.RELEASE_KEYSTORE_BASE64 }}'));
        for (const key of required.slice(1)) {
            assert.ok(source.includes('ORG_GRADLE_PROJECT_' + key + ': ${{ secrets.' + key + ' }}'));
        }
        assert.ok(source.includes('bash .github/scripts/prepare-release-signing.sh'));
        assert.ok(source.includes('if: always()'));
        assert.ok(source.includes('rm -f "$RUNNER_TEMP/release-signing.jks"'));
        if (workflow === 'test.yml') {
            assert.ok(source.includes('if: matrix.type != \'debug\''));
            assert.equal(source.includes('continue-on-error: true\n        run: |\n          if [ "${{ env.type }}"'), false);
        }
    });
}

test('CI signing preflight rejects missing inputs and protects temporary storage', () => {
    const source = read('.github/scripts/prepare-release-signing.sh');
    for (const key of ['RELEASE_KEYSTORE_BASE64', ...required.slice(1).map((key) => 'ORG_GRADLE_PROJECT_' + key)]) {
        assert.ok(source.includes(key));
    }
    assert.ok(source.includes('set -euo pipefail'));
    assert.ok(source.includes('umask 077'));
    assert.ok(source.includes('base64 --decode'));
    assert.ok(source.includes('ORG_GRADLE_PROJECT_RELEASE_STORE_FILE='));
});
