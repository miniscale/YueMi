// 编译真实 Coroutine 与许可边界 JUnit 测试；不调用 Gradle，产物仅写系统 temp。
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const cp = require('node:child_process');
const root = path.resolve(__dirname, '../../..');
const cache = path.join(os.homedir(), '.gradle/caches/modules-2/files-2.1');
function jar(group, artifact, version) {
  const base = path.join(cache, group, artifact, version);
  for (const hash of fs.readdirSync(base)) {
    const file = path.join(base, hash, `${artifact}-${version}.jar`);
    if (fs.existsSync(file)) return file;
  }
  throw new Error(`Missing cached dependency: ${artifact} ${version}`);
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
const output = fs.mkdtempSync(path.join(os.tmpdir(), 'coroutine-permit-'));
const debug = path.join(output, 'Debug.kt');
fs.writeFileSync(debug, 'package io.legado.app.utils\nfun Throwable.printOnDebug() { println("DEBUG " + this::class.java.name + ": " + message) }\n');
const target = path.join(output, 'classes');
function run(args) {
  const result = cp.spawnSync('java', args, { encoding: 'utf8', stdio: 'inherit', timeout: 120000 });
  if (result.error) throw result.error;
  if (result.status !== 0) process.exit(result.status || 1);
}
console.log(`Probe output: ${output}`);
console.log('Kotlin 2.4.21; JVM target 25; coroutines core/test 1.11.0; JUnit 4.13.2; cached dependencies only');
run(['-version']);
run(['-cp', compilerCp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-jvm-target', '25', '-classpath', dependencies, '-d', target,
  path.join(root, 'app/src/main/java/io/legado/app/help/coroutine/Coroutine.kt'),
  path.join(root, 'app/src/main/java/io/legado/app/help/coroutine/ActivelyCancelException.kt'),
  path.join(root, 'app/src/test/java/io/legado/app/help/coroutine/CoroutinePermitTest.kt'), debug]);
run(['-cp', [target, dependencies].join(path.delimiter), 'org.junit.runner.JUnitCore', 'io.legado.app.help.coroutine.CoroutinePermitTest']);
