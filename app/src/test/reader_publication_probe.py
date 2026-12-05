"""MNT-770E0: 无 Gradle 的源码片段 JVM 特征回归（非 Android 集成测试）。"""
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / 'app/src/main/java/io/legado/app/model/ReadBook.kt'


def block(text, start):
    opening = text.index('{', start)
    depth = 1
    end = opening + 1
    while depth:
        depth += (text[end] == '{') - (text[end] == '}')
        end += 1
    return text[opening + 1:end - 1]


def publication(text, entry):
    start = text.index('fun ' + entry + '(')
    body = block(text, start)
    if 'publishTextChapter(' in body:
        helper = text.index('fun publishTextChapter(')
        return block(text, text.index('when (offset)', helper))
    result = block(body, body.index('when (val offset'))
    result = re.sub(r'(cur|prev|next)ChapterLoadingLock\.withLock', '', result)
    return result.replace('index - 3,', 'index - ReadConstants.SCROLL_PAGE_UPDATE_THRESHOLD,')


def run():
    text = SOURCE.read_text(encoding='utf-8')
    entries = ['contentLoadFinish', 'contentLoadFinishAwait', 'contentLoadFinishLazy']
    bodies = [publication(text, e) for e in entries]
    normalized = [re.sub(r'\s+', '', b) for b in bodies]
    assert len(set(normalized)) == 1, '三入口发布体发生分叉'
    constant = (ROOT / 'app/src/main/java/io/legado/app/constant/ReadConstants.kt').read_text(encoding='utf-8')
    assert re.search(r'SCROLL_PAGE_UPDATE_THRESHOLD\s*=\s*3\b', constant)
    normal, awaiting, lazy = [block(text, text.index('fun ' + e + '(')) for e in entries]
    if 'fun prepareTextChapter(' in text:
        prepare = block(text, text.index('fun prepareTextChapter('))
        steps = ['ContentProcessor.get(', 'chapter.getDisplayTitle(', '.getContent(',
                 'loadReviewCards(', 'checkReviewCardLayout(', 'ChapterProvider.getTextChapterAsync(',
                 'LayoutContext.capture(']
        assert [prepare.index(s) for s in steps] == sorted(prepare.index(s) for s in steps)
        assert 'scope, book, chapter, displayTitle, reviewCards, simulatedChapterSize' in prepare
        assert 'prepareTextChapter(this, book, chapter, content, reviewTicket)' in normal
        assert 'prepareTextChapter(this@ReadBook, book, chapter, content, reviewTicket)' in awaiting
        assert 'prepareTextChapter(this, book, chapter, content, reviewTicket)' in lazy
        for lock in ['cur', 'prev', 'next']:
            locked = block(normal, normal.index(lock + 'ChapterLoadingLock.withLock'))
            assert 'publishTextChapter(' in locked
        assert normal.index('prepareTextChapter(') < normal.index('when (val offset')
        for direct in [awaiting, lazy]:
            assert 'withLock' not in direct and 'chapterLoadingJobs' not in direct
        assert lazy.index('textChapter.lazyContent = lazyContent') < lazy.index('publishTextChapter(')
        assert lazy.index('textChapter.useLazyLoading = true') < lazy.index('publishTextChapter(')
    assert normal.index('removeLoading(') < normal.index('if (canceled') < normal.index('beginReviewCardLayout(')
    assert normal.index('beginReviewCardLayout(') < normal.index('chapterLoadingJobs[chapter.index]?.cancel()')
    assert 'Coroutine.async(this, start = CoroutineStart.LAZY)' in normal
    assert normal.index('.onError {') < normal.index('.onSuccess {') < normal.index('chapterLoadingJobs[chapter.index] = job') < normal.index('job.start()')
    assert 'kotlin.runCatching {' in awaiting and 'return@onFailure' in awaiting
    assert 'catch (e: CancellationException)' in lazy and 'catch (e: Exception)' in lazy
    harness = r'''
import kotlin.math.max
object ReadConstants { const val SCROLL_PAGE_UPDATE_THRESHOLD = 3 }
class Book
class BookChapter
class Page(val index: Int, val matches: Boolean) { fun containPos(pos: Int) = matches }
class TextChapter(val layoutChannel: List<Page>) { fun cancelLayout() { events += "cancel" } }
val events = mutableListOf<String>()
val Main = Unit
suspend fun <T> withContext(context: Unit, action: suspend () -> T): T {
    events += "main"; return action()
}
fun List<Page>.receiveAsFlow() = this
fun List<Page>.collect() { events += "drain" }
var stale = false
suspend fun checkReviewCardLayout(ticket: Any, book: Book, chapter: BookChapter) {
    events += "check"
    if (stale) throw kotlin.coroutines.cancellation.CancellationException("stale")
}
class Callback {
    fun upMenuView() { events += "menu" }
    fun upContent(offset: Int, reset: Boolean) { events += "up:$offset:$reset" }
    fun onLayoutPageCompleted(index: Int, page: Page) { events += "page:$index" }
    fun contentLoadFinish() { events += "finish" }
}
var curTextChapter: TextChapter? = null
var prevTextChapter: TextChapter? = null
var nextTextChapter: TextChapter? = null
var callBack: Callback? = Callback()
var durChapterPos = 0
var durPageIndex = 0
var isScroll = false
fun curPageChanged() { events += "changed" }
PUBLICATION_FUNCTIONS
suspend fun publish(entry: Int, offset: Int, textChapter: TextChapter, upContent: Boolean, resetPageOffset: Boolean) {
    when (entry) {
        0 -> publish0(offset, textChapter, upContent, resetPageOffset)
        1 -> publish1(offset, textChapter, upContent, resetPageOffset)
        2 -> publish2(offset, textChapter, upContent, resetPageOffset)
    }
}
suspend fun main() {
    var cases = 0
    for (entry in 0..2) for (offset in -1..1) for (up in listOf(false, true))
    for (reset in listOf(false, true)) for (scroll in listOf(false, true))
    for (position in listOf(0, 2)) for (match in listOf(-1, 0, 2)) for (count in listOf(0, 1, 6)) {
        events.clear(); durPageIndex = position; isScroll = scroll
        val pages = (0 until count).map { Page(it, it == match) }
        val old = TextChapter(emptyList())
        curTextChapter = old; prevTextChapter = old; nextTextChapter = old
        publish(entry, offset, TextChapter(pages), up, reset)
        val expected = mutableListOf("main", "check", "cancel")
        if (offset == 0) {
            expected += "menu"
            var available = false
            for (page in pages) {
                if (!available && page.matches) {
                    if (up) expected += "up:0:$reset"
                    available = true
                }
                if (up && scroll && max(page.index - 3, 0) < position) expected += "up:0:false"
                expected += "page:${page.index}"
            }
            if (up) expected += "up:0:${!available && reset}"
            expected += listOf("changed", "finish")
        } else if (offset == -1) {
            expected += "drain"
            if (up) expected += "up:-1:$reset"
        } else if (up) {
            repeat(minOf(count, 2)) { expected += "up:1:$reset" }
        }
        check(events == expected) { "entry=$entry offset=$offset up=$up reset=$reset scroll=$scroll position=$position match=$match count=$count actual=$events expected=$expected" }
        cases++
    }
    for (entry in 0..2) for (offset in -1..1) {
        events.clear(); stale = true
        val old = TextChapter(emptyList())
        curTextChapter = old; prevTextChapter = old; nextTextChapter = old
        try {
            publish(entry, offset, TextChapter(emptyList()), true, true)
            error("stale ticket must cancel publication")
        } catch (expected: kotlin.coroutines.cancellation.CancellationException) {
            check(events == listOf("main", "check"))
            check(curTextChapter === old && prevTextChapter === old && nextTextChapter === old)
        }
        stale = false
    }
    println("PASS $cases publication cases + 9 stale-ticket cases (extracted production Kotlin; stubbed channel/Main)")
}
'''
    functions = []
    for index, body in enumerate(bodies):
        functions.append('suspend fun publish' + str(index) + '(offset: Int, textChapter: TextChapter, upContent: Boolean, resetPageOffset: Boolean) {\n'
                         'val book = Book(); val chapter = BookChapter(); val reviewTicket = Any()\n'
                         'when (offset) {' + body + '}\n}')
    harness = harness.replace('PUBLICATION_FUNCTIONS', '\n'.join(functions))
    cache = Path(os.environ['USERPROFILE']) / '.gradle/caches/modules-2/files-2.1'
    def jar(group, artifact, version):
        return next(p for p in (cache / group / artifact / version).glob('*/*.jar') if not p.name.endswith(('-sources.jar', '-javadoc.jar')))
    jars = [jar('org.jetbrains.kotlin', 'kotlin-reflect', '2.2.10'),
            jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', '2.3.21'),
            jar('org.jetbrains.kotlin', 'kotlin-stdlib', '2.3.21'),
            jar('org.jetbrains.kotlin', 'kotlin-script-runtime', '2.3.21'),
            jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.10.2'),
            jar('org.jetbrains', 'annotations', '23.0.0')]
    jars += [jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-test-jvm', '1.10.2'),
             jar('junit', 'junit', '4.13.2'), jar('org.hamcrest', 'hamcrest-core', '1.3')]
    cp = os.pathsep.join(map(str, jars))
    with tempfile.TemporaryDirectory(prefix='reader-publication-') as tmp:
        kt = Path(tmp) / 'PublicationProbe.kt'
        kt.write_text(harness, encoding='utf-8')
        subprocess.run(['java', '-cp', cp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-classpath', cp, '-d', tmp, str(kt)], check=True)
        subprocess.run(['java', '-cp', cp + os.pathsep + tmp, 'PublicationProbeKt'], check=True)
        # 第二层运行真实入口源码、真实链式 Coroutine 包装与 Channel；仅隔离 Android 协作者。
        start = text.index('    private suspend fun prepareTextChapter(')
        end = text.index('    /**\n     * 预下载时', start)
        fixture = (ROOT / 'app/src/test/ReaderLoadEntryProbe.kt').read_text(encoding='utf-8')
        fixture = fixture.replace('    // READER_LOAD_IMPLEMENTATION', text[start:end])
        fixture_path = Path(tmp) / 'ReaderLoadEntryProbe.kt'
        fixture_path.write_text(fixture, encoding='utf-8')
        debug_stub = Path(tmp) / 'PrintOnDebug.kt'
        debug_stub.write_text('package io.legado.app.utils\nfun Throwable.printOnDebug() {}\n', encoding='utf-8')
        coroutine_dir = ROOT / 'app/src/main/java/io/legado/app/help/coroutine'
        subprocess.run(['java', '-cp', cp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
                        '-no-stdlib', '-no-reflect', '-classpath', cp, '-d', tmp,
                        str(fixture_path), str(debug_stub), str(coroutine_dir / 'Coroutine.kt'),
                        str(coroutine_dir / 'ActivelyCancelException.kt')], check=True)
        subprocess.run(['java', '-cp', cp + os.pathsep + tmp,
                        'org.junit.runner.JUnitCore', 'ReaderLoadEntryProbe'], check=True)


if __name__ == '__main__':
    run()
