// 用本地已有编译器缓存运行真实 Kotlin 测试，不启动 Gradle。
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { spawnSync } = require('node:child_process');
const root = path.resolve(__dirname, '../../..');
const cache = path.join(os.homedir(), '.gradle/caches/modules-2/files-2.1');
function jar(group, artifact, version) {
  const dir = path.join(cache, group, artifact, version);
  for (const hash of fs.readdirSync(dir)) {
    for (const name of fs.readdirSync(path.join(dir, hash))) {
      if (name.endsWith('.jar') && !name.endsWith('-sources.jar') && !name.endsWith('-javadoc.jar')) return path.join(dir, hash, name);
    }
  }
  throw Error('Missing cached jar: ' + artifact);
}
const cp = [
  ['org.jetbrains.kotlin', 'kotlin-reflect', '2.2.10'],
  ['org.jetbrains.kotlin', 'kotlin-compiler-embeddable', '2.4.21'],
  ['org.jetbrains.kotlin', 'kotlin-stdlib', '2.4.21'],
  ['org.jetbrains.kotlin', 'kotlin-script-runtime', '2.4.21'],
  ['org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0'],
  ['org.jetbrains.kotlinx', 'kotlinx-coroutines-test-jvm', '1.11.0'],
  ['org.jetbrains', 'annotations', '23.0.0'],
  ['junit', 'junit', '4.13.2'], ['org.hamcrest', 'hamcrest-core', '1.3']
].map(args => jar(...args)).join(path.delimiter);
const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'read-record-test-'));
function run(args) {
  const result = spawnSync('java', args, {encoding: 'utf8', timeout: 30000});
  process.stdout.write(result.stdout || ''); process.stderr.write(result.stderr || '');
  if (result.status !== 0) throw Error('JVM test failed: ' + result.status);
}
try {
  run(['-cp', cp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-classpath', cp, '-d', temp,
    path.join(root, 'app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordBookResolver.kt'),
    path.join(root, 'app/src/test/java/io/legado/app/ui/book/readRecord/ReadRecordBookResolverTest.kt')]);
  run(['-cp', cp + path.delimiter + temp, 'org.junit.runner.JUnitCore', 'io.legado.app.ui.book.readRecord.ReadRecordBookResolverTest']);
} finally { fs.rmSync(temp, {recursive: true, force: true}); }
