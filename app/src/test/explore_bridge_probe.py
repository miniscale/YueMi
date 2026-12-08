"""原样编译 WebJsExtensions 的纯 JVM companion 并运行来源校验测试；不启动 Gradle。"""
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
source = (root / 'app/src/main/java/io/legado/app/help/webView/WebJsExtensions.kt').read_text(encoding='utf-8')
companion = source[source.index('    companion object{'):]
with tempfile.TemporaryDirectory(prefix='explore-bridge-') as tmp:
    directory = Path(tmp)
    generated = {
        'WebJsExtensions.kt': '''package io.legado.app.help.webView
import java.net.URI
import java.util.Locale
import java.util.UUID
import io.legado.app.data.entities.BaseSource
import io.legado.app.model.SharedJsScope
class WebJsExtensions {
''' + companion,
        'BaseSource.kt': 'package io.legado.app.data.entities\nclass BaseSource(val jsLib: String? = null)',
        'SharedJsScope.kt': 'package io.legado.app.model\nobject SharedJsScope { fun getJsLibString(jsLib: String?) = jsLib }',
        'InjectionProbe.kt': '''package io.legado.app.help.webView
import io.legado.app.data.entities.BaseSource
import java.io.File
fun main(args: Array<String>) {
    File(args[0]).writeText(WebJsExtensions.buildUseWebInjection(BaseSource("function sourceHelper(){return ajaxAwait('source-lib');}")))
}
'''
    }
    files = []
    for name, text in generated.items():
        file = directory / name
        file.write_text(text, encoding='utf-8')
        files.append(file)
    files.append(root / 'app/src/test/java/io/legado/app/help/webView/RssBridgeSecurityTest.kt')
    subprocess.run(['java', '-cp', cp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-classpath', cp, '-d', tmp, *map(str, files)], check=True)
    subprocess.run(['java', '-cp', cp + os.pathsep + tmp, 'org.junit.runner.JUnitCore', 'io.legado.app.help.webView.RssBridgeSecurityTest'], check=True)
    injection = directory / 'injection.js'
    subprocess.run(['java', '-cp', cp + os.pathsep + tmp, 'io.legado.app.help.webView.InjectionProbeKt', str(injection)], check=True)
    node = Path(os.environ['USERPROFILE']) / '.dsh/dsh-runtimes/dsh-primary-runtime/dependencies/node/bin/node.exe'
    subprocess.run([str(node), str(root / 'app/src/test/explore-bridge-security.cjs'), str(injection)], check=True)
