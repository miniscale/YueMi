// 独立协程 JVM 探针：编译真实源码，由 JUnitCore 发现并运行全部测试，仅在系统 temp 写产物。
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const cp = require('node:child_process');
const crypto = require('node:crypto');
const root = path.resolve(__dirname, '../../..');
const cache = path.join(os.homedir(), '.gradle/caches/modules-2/files-2.1');
function jar(group, artifact, version) {
  const base = path.join(cache, group, artifact, version);
  for (const hash of fs.readdirSync(base)) {
    const file = path.join(base, hash, `${artifact}-${version}.jar`);
    if (fs.existsSync(file)) return file;
  }
  throw new Error(`Missing ${artifact} ${version}`);
}
const kotlin = '2.4.21';
const stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', kotlin);
const coroutines = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0');
const coroutinesTest = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-test-jvm', '1.11.0');
const compiler = jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', kotlin);
const annotations = jar('org.jetbrains', 'annotations', '23.0.0');
const junit = jar('junit', 'junit', '4.13.2');
const hamcrest = jar('org.hamcrest', 'hamcrest-core', '1.3');
const reflect = jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10');
const scriptRuntime = jar('org.jetbrains.kotlin', 'kotlin-script-runtime', kotlin);
const dependencies = [stdlib, coroutines, coroutinesTest, annotations, junit, hamcrest].join(path.delimiter);
const compilerCp = [compiler, stdlib, reflect, scriptRuntime, coroutines, annotations].join(path.delimiter);
const output = fs.mkdtempSync(path.join(os.tmpdir(), 'coroutine-timeout-'));
// 仅替代日志扩展；协程实现、取消异常类和所有测试直接编译仓库原文件。
const debug = path.join(output, 'Debug.kt');
fs.writeFileSync(debug, `package io.legado.app.utils
fun Throwable.printOnDebug() { println("DEBUG " + this::class.java.name + ": " + message) }
`);
const sources = [
  path.join(root, 'app/src/main/java/io/legado/app/help/coroutine/Coroutine.kt'),
  path.join(root, 'app/src/main/java/io/legado/app/help/coroutine/ActivelyCancelException.kt'),
  path.join(root, 'app/src/test/java/io/legado/app/help/coroutine/CoroutineTest.kt'),
];
function hashes() {
  return Object.fromEntries(sources.map(file => [path.relative(root, file), crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex')]));
}
const before = hashes();
fs.writeFileSync(path.join(output, 'sources-before.json'), JSON.stringify(before, null, 2));
function run(label, args) {
  fs.appendFileSync(path.join(output, 'commands.log'), JSON.stringify(['java', ...args]) + '\n');
  const result = cp.spawnSync('java', args, { encoding: 'utf8' });
  fs.writeFileSync(path.join(output, `${label}.log`), (result.stdout || '') + (result.stderr || ''));
  if (result.stdout) process.stdout.write(result.stdout);
  if (result.stderr) process.stderr.write(result.stderr);
  if (result.error) throw result.error;
  if (result.status !== 0) throw new Error(`${label} exited with ${result.status}`);
}
console.log(`Probe output: ${output}`);
console.log('Kotlin 2.4.21; coroutines core/test 1.11.0; JUnit 4.13.2; cached dependencies only');
console.log('Scope: real Coroutine JVM permit/cancel logic; no Android/ViewModel/lifecycle integration');
const target = path.join(output, 'classes');
try {
  run('java-version', ['-version']);
  run('compile', ['-cp', compilerCp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-jvm-target', '25', '-classpath', dependencies, '-d', target, ...sources, debug]);
  run('junit', ['-cp', [target, dependencies].join(path.delimiter), 'org.junit.runner.JUnitCore', 'io.legado.app.help.coroutine.CoroutineTest']);
} finally {
  const after = hashes();
  fs.writeFileSync(path.join(output, 'sources-after.json'), JSON.stringify(after, null, 2));
  if (JSON.stringify(before) !== JSON.stringify(after)) throw new Error('Sources changed concurrently; rerun required');
  console.log('Source hashes unchanged');
}
