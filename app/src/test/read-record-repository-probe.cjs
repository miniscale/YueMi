// 完整编译当前DAO/Repository/真实实体及原JUnit；Fake只替代数据库执行，不提供Room事务包装。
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
  throw new Error(`Missing cached jar: ${artifact} ${version}`);
}
const kotlin = '2.4.21';
const stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', kotlin);
const core = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0');
const annotations = jar('org.jetbrains', 'annotations', '23.0.0');
const compilerCp = [jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', kotlin), stdlib, core, annotations,
  jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10'), jar('org.jetbrains.kotlin', 'kotlin-script-runtime', kotlin)].join(path.delimiter);
const dependencies = [stdlib, core, annotations, jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-test-jvm', '1.11.0'),
  jar('androidx.room', 'room-common-jvm', '2.8.5'),
  jar('junit', 'junit', '4.13.2'), jar('org.hamcrest', 'hamcrest-core', '1.3')].join(path.delimiter);
const sources = [
  'app/src/main/java/io/legado/app/data/dao/ReadRecordDao.kt',
  'app/src/main/java/io/legado/app/data/repository/ReadRecordRepository.kt',
  'app/src/main/java/io/legado/app/domain/model/ReadTimelineSession.kt',
  ...['ReadRecord', 'ReadRecordDetail', 'ReadRecordSession', 'ReadRecordSessionDisplay', 'ReadRecordTimelineDay']
    .map(name => `app/src/main/java/io/legado/app/data/entities/readRecord/${name}.kt`),
  'app/src/test/java/io/legado/app/data/repository/ReadRecordRepositoryTest.kt',
].map(file => path.join(root, file));
function hashes() {
  return Object.fromEntries(sources.map(file => [path.relative(root, file), crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex')]));
}
const before = hashes();
const output = fs.mkdtempSync(path.join(os.tmpdir(), 'read-record-repository-'));
fs.writeFileSync(path.join(output, 'sources-before.json'), JSON.stringify(before, null, 2));
const stub = path.join(output, 'PlatformConstants.kt');
fs.writeFileSync(stub, `package io.legado.app.constant
object AppConst { val androidId = "jvm-probe" }
object AppLog {
    fun put(message: String, error: Throwable, display: Boolean) { println("LOG " + message + ": " + error) }
}
`);
function run(label, args) {
  fs.appendFileSync(path.join(output, 'commands.log'), JSON.stringify(['java', ...args]) + '\n');
  const result = cp.spawnSync('java', args, { encoding: 'utf8', timeout: 120000 });
  fs.writeFileSync(path.join(output, label + '.log'), (result.stdout || '') + (result.stderr || ''));
  if (result.stdout) process.stdout.write(result.stdout);
  if (result.stderr) process.stderr.write(result.stderr);
  if (result.error) throw result.error;
  if (result.status !== 0) throw new Error(`${label} exited with ${result.status}`);
}
console.log(`Probe output: ${output}`);
console.log('Real full DAO, Repository, domain DTO and 5 entities; original RepositoryTest with FakeReadRecordDao default-method delegation');
console.log('Only AppConst/AppLog are platform stubs; cached Room annotations 2.8.5; NOT Room codegen/SQL/transaction rollback/Flow integration');
try {
  const target = path.join(output, 'classes');
  run('java-version', ['-version']);
  run('compile', ['-cp', compilerCp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-jvm-target', '25', '-classpath', dependencies, '-d', target, stub, ...sources]);
  run('junit', ['-cp', [target, dependencies].join(path.delimiter), 'org.junit.runner.JUnitCore', 'io.legado.app.data.repository.ReadRecordRepositoryTest']);
} finally {
  const after = hashes();
  fs.writeFileSync(path.join(output, 'sources-after.json'), JSON.stringify(after, null, 2));
  if (JSON.stringify(before) !== JSON.stringify(after)) throw new Error('Sources changed concurrently; rerun required');
  console.log('Source hashes unchanged');
}
