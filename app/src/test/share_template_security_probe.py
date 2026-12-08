"""直接编译真实模板 ZIP 导入核心并执行 JVM 安全回归，不启动 Gradle。"""
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[3]
cache = Path(os.environ['USERPROFILE']) / '.gradle/caches/modules-2/files-2.1'
def jar(group, artifact, version):
    return next(p for p in (cache / group / artifact / version).glob('*/*.jar') if not p.name.endswith(('-sources.jar', '-javadoc.jar')))
jars = [jar('org.jetbrains.kotlin', 'kotlin-reflect', '2.2.10'),
        jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', '2.3.21'),
        jar('org.jetbrains.kotlin', 'kotlin-stdlib', '2.3.21'),
        jar('org.jetbrains.kotlin', 'kotlin-script-runtime', '2.3.21'),
        jar('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.10.2'),
        jar('org.jetbrains', 'annotations', '23.0.0'),
        jar('junit', 'junit', '4.13.2'), jar('org.hamcrest', 'hamcrest-core', '1.3')]
cp = os.pathsep.join(map(str, jars))
sources = [root / 'app/src/main/java/io/legado/app/help/config/ShareNoteTemplateZipImporter.kt',
           root / 'app/src/main/java/io/legado/app/help/config/ThemeImportBudget.kt',
           root / 'app/src/test/java/io/legado/app/help/config/ShareNoteTemplateZipImporterTest.kt']
with tempfile.TemporaryDirectory(prefix='share-template-security-') as tmp:
    subprocess.run(['java', '-cp', cp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-classpath', cp, '-d', tmp, *map(str, sources)], check=True)
    subprocess.run(['java', '-cp', cp + os.pathsep + tmp, 'org.junit.runner.JUnitCore', 'io.legado.app.help.config.ShareNoteTemplateZipImporterTest'], check=True)

# 原样编译生产 Manager；仅替换 Android 环境外壳，ZIP、文件、预算、元数据解析均使用真实实现。
manager = root / 'app/src/main/java/io/legado/app/help/config/ShareNoteTemplateManager.kt'
jsoup = jar('org.jsoup', 'jsoup', '1.16.2')
cp += os.pathsep + str(jsoup)
stubs = {
    'Keep.kt': 'package androidx.annotation\nannotation class Keep',
    'Context.kt': '''package splitties.init
import java.io.File
class Assets { fun open(name: String) = File(name).inputStream() }
class Context { var directory = File("."); val assets = Assets() }
val appCtx = Context()
''',
    'Utils.kt': '''package io.legado.app.utils
import java.io.File
import splitties.init.Context
val Context.externalFiles: File get() = directory
fun File.getFile(name: String) = File(this, name)
fun Context.getPrefString(key: String, default: String): String? = default
fun Context.putPrefString(key: String, value: String) {}
fun String.normalizeFileName() = replace(Regex("[^a-zA-Z0-9_.-]"), "_")
object FileUtils { fun delete(file: File, deleteRootDir: Boolean) { file.deleteRecursively() } }
''',
    'Zip.kt': '''package io.legado.app.utils.compress
import java.io.File
object ZipUtils { fun zipFile(source: File, target: File): Boolean = error("unused") }
''',
    'ManagerProbe.kt': '''package io.legado.app.help.config
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
fun main() = runBlocking {
    val root = Files.createTempDirectory("template-manager-").toFile()
    splitties.init.appCtx.directory = root
    val zipFile = File(root, "template.zip")
    fun archive(size: Int) {
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("folder/template.html"))
            zip.write(ByteArray(size) { 32 })
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("folder/asset.txt"))
            zip.write("asset".toByteArray())
            zip.closeEntry()
        }
    }
    try {
        archive(1048577)
        check(runCatching { ShareNoteTemplateManager.importZip(zipFile) }.exceptionOrNull() is IllegalArgumentException)
        check(ShareNoteTemplateManager.rootDir.list()!!.toSet() == setOf("temp"))
        check(File(ShareNoteTemplateManager.rootDir, "temp").list()!!.isEmpty())
        archive(1048576)
        val first = ShareNoteTemplateManager.importZip(zipFile)
        val second = ShareNoteTemplateManager.importZip(zipFile)
        check(first.localDir != second.localDir)
        check(File(first.localDir, "template.html").length() == 1048576L)
        check(File(first.localDir, "asset.txt").readText() == "asset")
        check(File(second.localDir, "asset.txt").readText() == "asset")
        check(File(ShareNoteTemplateManager.rootDir, "temp").list()!!.isEmpty())
        println("Production Manager: 1MiB boundary, ZIP resource publication, same-name collision and work cleanup passed")
    } finally { root.deleteRecursively() }
}
'''
}
with tempfile.TemporaryDirectory(prefix='share-template-manager-') as tmp:
    generated = []
    for name, text in stubs.items():
        file = Path(tmp) / name
        file.write_text(text, encoding='utf-8')
        generated.append(file)
    subprocess.run(['java', '-cp', cp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-classpath', cp, '-d', tmp, *map(str, sources[:2] + [manager] + generated)], check=True)
    subprocess.run(['java', '-cp', cp + os.pathsep + tmp, 'io.legado.app.help.config.ManagerProbeKt'], check=True)
