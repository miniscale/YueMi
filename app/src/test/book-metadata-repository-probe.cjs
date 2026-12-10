// 编译完整生产BookRepository/Loader，计数DAO替身调用，验证取消/代次；不是Room SQL trace或真实网络性能。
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
const stdlib = jar('org.jetbrains.kotlin', 'kotlin-stdlib', '2.4.21');
const core = jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.11.0');
const annotations = jar('org.jetbrains', 'annotations', '23.0.0');
const dependencies = [stdlib, core, annotations].join(path.delimiter);
const compilerCp = [jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', '2.4.21'), stdlib, core, annotations,
  jar('org.jetbrains.kotlin', 'kotlin-reflect', '1.6.10'), jar('org.jetbrains.kotlin', 'kotlin-script-runtime', '2.4.21')].join(path.delimiter);
const sources = [
  'data/repository/BookRepository.kt', 'data/repository/ReadRecordMetadataLoader.kt',
  'domain/model/ReadRecordBookKey.kt', 'domain/gateway/ReadRecordMetadataGateway.kt',
  'domain/model/ReadTimelinePager.kt', 'domain/model/ReadTimelineSession.kt',
].map(file => path.join(root, 'app/src/main/java/io/legado/app', file));
function hashes() {
  const tracked = [...sources, path.join(root, 'app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordViewModel.kt')];
  return Object.fromEntries(tracked.map(file => [path.relative(root, file), crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex')]));
}
const vmPath = path.join(root, 'app/src/main/java/io/legado/app/ui/book/readRecord/ReadRecordViewModel.kt');
const vm = fs.readFileSync(vmPath, 'utf8');
const prepare = vm.match(/        onPrepare = (\{[\s\S]*?)\n        onPage =/)?.[1]?.trim().replace(/,$/, '');
if (!prepare) throw new Error('Cannot extract VM onPrepare callback');
const before = hashes();
const output = fs.mkdtempSync(path.join(os.tmpdir(), 'book-metadata-repository-'));
const stubs = {
  'Constants.kt': `package io.legado.app.constant
object PreferKey { const val defaultCoverDark = "dark"; const val defaultCover = "light" }
object AppLog { val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>(); fun put(message: String, error: Throwable) { errors.add(error) } }
`,
  'Config.kt': `package io.legado.app.help.config
object AppConfig { var isNightTheme = false }
`,
  'Context.kt': `package splitties.init
val appCtx = Any()
`,
  'Preferences.kt': `package io.legado.app.utils
fun Any.getPrefString(key: String): String? = "default-cover"
`,
  'Gallery.kt': `package io.legado.app.data.repository
class CoverGalleryRepository { fun getDefaultCoverPath(): String? = null }
`,
  'Book.kt': `package io.legado.app.data.entities
data class Book(var name: String = "", var author: String = "", var bookUrl: String = "", var durChapterTitle: String? = null, var customCoverUrl: String? = null, var coverUrl: String? = null) {
    fun getDisplayCover(): String? = customCoverUrl?.takeIf { it.isNotBlank() } ?: coverUrl
}
`,
  'Dao.kt': `package io.legado.app.data.dao
import io.legado.app.data.entities.Book
class BookDao {
    val batches = java.util.concurrent.CopyOnWriteArrayList<List<String>>()
    val directReads = java.util.concurrent.atomic.AtomicInteger()
    val updates = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
    val books = java.util.concurrent.CopyOnWriteArrayList<Book>()
    var beforeRead: () -> Unit = {}
    fun findByName(vararg names: String): List<Book> { batches.add(names.toList()); beforeRead(); return books.filter { it.name in names } }
    fun getBook(name: String, author: String): Book? { directReads.incrementAndGet(); return books.firstOrNull { it.name == name && it.author == author } }
    fun getBookByName(name: String): Book? = books.firstOrNull { it.name == name }
    fun fillMissingReadRecordCover(url: String, cover: String): Int { updates.add(url to cover); return 1 }
}
`,
  'Database.kt': `package io.legado.app.data
class Chapter(val title: String)
class ChapterDao { fun getChapter(url: String, index: Int): Chapter? = null }
class Database { val bookDao = io.legado.app.data.dao.BookDao(); val bookChapterDao = ChapterDao() }
val appDb = Database()
`,
  'Cover.kt': `package io.legado.app.model
import io.legado.app.data.entities.Book
object BookCover {
    var resolve: suspend (Book) -> String? = { "found-" + it.bookUrl }
    fun getGalleryDefaultCover(url: String, display: String?): String? = null
    suspend fun searchCover(book: Book): String? = resolve(book)
}
`,
  'Probe.kt': `package probe
import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.BookRepository
import io.legado.app.domain.model.ReadRecordBookKey
import io.legado.app.model.BookCover
import io.legado.app.constant.AppLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

fun book(index: Int) = Book("name-" + index, "author-" + index, "url-" + index, "chapter-" + index)
suspend fun waitFor(gate: CountDownLatch) = withContext(Dispatchers.IO) { check(gate.await(10, TimeUnit.SECONDS)) { "Timed out waiting for gated production request" } }
fun main() = runBlocking {
    var passed = 0
    suspend fun test(name: String, body: suspend CoroutineScope.() -> Unit) {
        BookCover.resolve = { "found-" + it.bookUrl }; AppLog.errors.clear()
        withTimeout(15000) { coroutineScope { body() } }
        passed++; println("PASS " + name)
    }
    test("50 row consumers after prepare share one batch and no direct book lookup") {
        val dao = BookDao(); val values = (1..50).map(::book)
        values.forEach { it.coverUrl = "existing-" + it.bookUrl }; dao.books.addAll(values)
        // 相同书名不同作者由生产Repository过滤，不让批量结果串书。
        dao.books.add(values.first().copy(author = "other", durChapterTitle = "wrong"))
        val repo = BookRepository(dao)
        repo.prepareReadRecordMetadata(values.map { ReadRecordBookKey(it.name, it.author) })
        values.map { value -> async {
            check(repo.getBookDurChapterTitle(value.name, value.author) == value.durChapterTitle)
            check(repo.getBookCoverByNameAndAuthor(value.name, value.author) == "existing-" + value.bookUrl)
        } }.awaitAll()
        check(dao.batches.size == 1 && dao.batches.single().size == 50 && dao.directReads.get() == 0)
        println("MEASURE prepared-first: batchCalls=1; directBookReads=0; rows=50")
    }
    test("one visible row racing page prepare uses at most two DAO batches") {
        val dao = BookDao(); val values = (1..50).map(::book); dao.books.addAll(values)
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        dao.beforeRead = { if (dao.batches.size == 1) { entered.countDown(); check(release.await(10, TimeUnit.SECONDS)) } }
        val repo = BookRepository(dao)
        val visible = async { repo.getBookDurChapterTitle(values[0].name, values[0].author) }
        try {
            waitFor(entered)
            val prepare = async { repo.prepareReadRecordMetadata(values.map { ReadRecordBookKey(it.name, it.author) }) }
            yield(); release.countDown(); visible.await(); prepare.await()
            check(dao.batches.size == 2 && dao.batches.map { it.size }.sorted() == listOf(1, 49))
            println("MEASURE row-first: batchCalls=2; batchSizes=[1,49]")
        } finally { release.countDown() }
    }
    test("all visible rows before prepare expose actual worst-case DAO calls") {
        val dao = BookDao(); val values = (1..50).map(::book); dao.books.addAll(values)
        val repo = BookRepository(dao)
        for (value in values) repo.getBookDurChapterTitle(value.name, value.author)
        repo.prepareReadRecordMetadata(values.map { ReadRecordBookKey(it.name, it.author) })
        check(dao.batches.size == 50)
        println("MEASURE all-rows-first: batchCalls=50; NOT a universal <=2 guarantee")
    }
    test("cover requests share four permits; cancellation releases permits for next requests") {
        val dao = BookDao(); val values = (1..50).map(::book); dao.books.addAll(values)
        val repo = BookRepository(dao); val active = AtomicInteger(); val peak = AtomicInteger()
        val entered = CountDownLatch(4); val release = CompletableDeferred<Unit>()
        BookCover.resolve = {
            val current = active.incrementAndGet(); peak.accumulateAndGet(current, ::maxOf); entered.countDown()
            try { release.await(); "found-" + it.bookUrl } finally { active.decrementAndGet() }
        }
        repo.prepareReadRecordMetadata(values.map { ReadRecordBookKey(it.name, it.author) })
        val jobs = values.map { value -> async { repo.getBookCoverByNameAndAuthor(value.name, value.author) } }
        waitFor(entered); check(active.get() == 4)
        jobs.forEach { it.cancel() }; jobs.forEach { it.join() }
        check(active.get() == 0 && peak.get() == 4 && dao.updates.isEmpty() && AppLog.errors.isEmpty())
        BookCover.resolve = { "after-cancel" }
        check(repo.getBookCoverByNameAndAuthor(values[0].name, values[0].author) == "after-cancel")
        check(dao.updates.size == 1)
    }
    test("invalidation prevents late old cover from entering new generation cache") {
        val dao = BookDao(); val original = book(1); dao.books.add(original)
        val repo = BookRepository(dao); val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        BookCover.resolve = { captured -> withContext(NonCancellable) { entered.complete(Unit); release.await(); "old-cover" } }
        val old = async { repo.getBookCoverByNameAndAuthor(original.name, original.author) }
        entered.await(); repo.invalidateReadRecordMetadata()
        dao.books.clear(); dao.books.add(original.copy(coverUrl = "new-cover"))
        check(repo.getBookCoverByNameAndAuthor(original.name, original.author) == "new-cover")
        release.complete(Unit); old.await()
        check(repo.getBookCoverByNameAndAuthor(original.name, original.author) == "new-cover")
        check(dao.batches.size == 2)
    }
    test("real Pager and extracted VM prepare publish 50 rows after one batch") {
        val dao = BookDao(); val values = (1..50).map(::book); dao.books.addAll(values)
        val bookRepository = BookRepository(dao)
        val pager = io.legado.app.domain.model.ReadTimelinePager(this, 50,
            loadPage = { _, _, _ -> values.mapIndexed { index, value ->
                io.legado.app.domain.model.ReadTimelineRecord(id = index.toLong() + 1, deviceId = "device",
                    bookName = value.name, bookAuthor = value.author, startTime = 100, endTime = 200)
            } },
            onPrepare = ${prepare},
        )
        val rendered = async {
            pager.state.first { it.sessions.isNotEmpty() }.sessions.map { row -> async {
                check(bookRepository.getBookDurChapterTitle(row.bookName, row.bookAuthor) == "chapter-" + row.bookName.removePrefix("name-"))
            } }.awaitAll()
        }
        pager.refresh(io.legado.app.domain.model.ReadTimelineQuery("", null)); rendered.await()
        check(dao.batches.size == 1 && dao.batches.single().size == 50)
        println("MEASURE pager+VM-prepare: batchCalls=1; rows=50")
    }
    check(passed == 6); println("RESULT 6/6 tests passed")
}
`,
};
const files = Object.entries(stubs).map(([name, text]) => {
  const file = path.join(output, name); fs.writeFileSync(file, text); return file;
});
fs.writeFileSync(path.join(output, 'sources-before.json'), JSON.stringify(before, null, 2));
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
console.log('Real complete BookRepository/MetadataLoader/Gateway/Key; counting DAO/entity/config/network stubs; NOT real SQLite, Android UI, or network performance');
try {
  const target = path.join(output, 'classes');
  run('java-version', ['-version']);
  run('compile', ['-cp', compilerCp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-jvm-target', '25', '-classpath', dependencies, '-d', target, ...sources, ...files]);
  run('probe', ['-cp', [target, dependencies].join(path.delimiter), 'probe.ProbeKt']);
} finally {
  const after = hashes(); fs.writeFileSync(path.join(output, 'sources-after.json'), JSON.stringify(after, null, 2));
  if (JSON.stringify(before) !== JSON.stringify(after)) throw new Error('Source changed concurrently; rerun required');
  console.log('Source hashes unchanged');
}
