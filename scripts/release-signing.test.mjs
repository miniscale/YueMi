import assert from 'node:assert/strict';
import { readFileSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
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

function stepSource(source, name) {
    const start = source.indexOf('      - name: ' + name + '\n');
    assert.notEqual(start, -1);
    const end = source.indexOf('\n      - ', start + 1);
    return source.slice(start, end === -1 ? undefined : end);
}

for (const [workflow, buildStep] of [['test.yml', 'Build With Gradle'], ['release.yml', '开始打包']]) {
    test(workflow + ' preserves signing across isolated prepare and Gradle processes without leaking secrets', () => {
        const source = read('.github/workflows/' + workflow);
        const prepare = stepSource(source, 'Prepare protected release signing');
        const build = stepSource(source, buildStep);
        const dir = mkdtempSync(join(tmpdir(), 'release-signing-'));
        const baseEnv = { ...process.env };
        for (const key of Object.keys(baseEnv)) {
            if (key.startsWith('ORG_GRADLE_PROJECT_RELEASE_') || key === 'RELEASE_KEYSTORE_BASE64') delete baseEnv[key];
        }
        const secrets = {
            RELEASE_KEYSTORE_BASE64: Buffer.from('fake certificate bytes').toString('base64'),
            RELEASE_KEY_ALIAS: 'alias with spaces $() `literal` %',
            RELEASE_STORE_PASSWORD: 'store\nINJECTED=bad\r\nEOF\n',
            RELEASE_KEY_PASSWORD: 'key="quoted" $HOME \\ literal\n',
        };
        const stepEnv = (step) => Object.fromEntries(
            [...step.matchAll(/^          (\w+): \$\{\{ secrets\.(\w+) \}\}$/gm)]
                .map(([, name, secret]) => [name, secrets[secret]]),
        );
        try {
            const envFile = join(dir, 'github-env').replaceAll('\\', '/');
            const result = spawnSync('bash', [fileURLToPath(new URL('../.github/scripts/prepare-release-signing.sh', import.meta.url)).replaceAll('\\', '/')], {
                env: { ...baseEnv, ...stepEnv(prepare), RUNNER_TEMP: dir.replaceAll('\\', '/'), GITHUB_ENV: envFile },
                encoding: 'utf8',
            });
            assert.equal(result.status, 0, result.stderr);
            const exported = readFileSync(envFile, 'utf8');
            const lines = exported.trimEnd().split('\n');
            assert.equal(lines.length, 1, 'only the file path belongs in GITHUB_ENV');
            const inherited = Object.fromEntries(lines.map((line) => {
                const index = line.indexOf('=');
                assert.ok(index > 0);
                return [line.slice(0, index), line.slice(index + 1)];
            }));
            for (const value of Object.values(secrets)) {
                assert.equal((result.stdout + result.stderr + exported).includes(value), false, 'secret must not enter logs or GITHUB_ENV');
            }
            // 新进程只继承 runner 导出的值与构建 step 自身 env，不能借用 prepare 的环境。
            const next = spawnSync(process.execPath, ['--input-type=module', '-e', `
                import { readFileSync } from 'node:fs';
                const expected = JSON.parse(process.argv[1]);
                const keys = ${JSON.stringify(required.slice(1))};
                const ok = keys.every(key => process.env['ORG_GRADLE_PROJECT_' + key] === expected[key])
                    && readFileSync(process.env.ORG_GRADLE_PROJECT_RELEASE_STORE_FILE, 'utf8') === 'fake certificate bytes'
                    && !process.env.INJECTED && !process.env.RELEASE_KEYSTORE_BASE64;
                process.exitCode = ok ? 0 : 1;
            `, JSON.stringify(secrets)], {
                env: { ...baseEnv, ...inherited, ...stepEnv(build) }, encoding: 'utf8',
            });
            assert.equal(next.status, 0, 'Gradle step must receive all four signing values exactly');
        } finally {
            rmSync(dir, { recursive: true, force: true });
        }
    });
}

test('signing rejects newline injection in runner path before writing GITHUB_ENV', () => {
    const dir = mkdtempSync(join(tmpdir(), 'release-signing-injection-'));
    try {
        const envFile = join(dir, 'github-env');
        const result = spawnSync('bash', [fileURLToPath(new URL('../.github/scripts/prepare-release-signing.sh', import.meta.url)).replaceAll('\\', '/')], {
            env: { ...process.env, RELEASE_KEYSTORE_BASE64: 'eA==',
                ORG_GRADLE_PROJECT_RELEASE_KEY_ALIAS: 'a', ORG_GRADLE_PROJECT_RELEASE_STORE_PASSWORD: 'b',
                ORG_GRADLE_PROJECT_RELEASE_KEY_PASSWORD: 'c', RUNNER_TEMP: dir.replaceAll('\\', '/') + '\nINJECTED=bad',
                GITHUB_ENV: envFile.replaceAll('\\', '/') }, encoding: 'utf8',
        });
        assert.notEqual(result.status, 0);
        assert.match(result.stderr, /RUNNER_TEMP.*single line/);
    } finally {
        rmSync(dir, { recursive: true, force: true });
    }
});
