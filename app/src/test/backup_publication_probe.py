"""直接编译并执行真实备份发布 helper 的 JVM 回归，不启动 Gradle。"""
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
sources = [root / 'app/src/main/java/io/legado/app/help/storage/BackupPublication.kt',
           root / 'app/src/test/java/io/legado/app/help/storage/BackupPublicationFailureTest.kt']
cloud = root / 'app/src/main/java/io/legado/app/help/storage/CloudBackupOutcome.kt'
if cloud.exists():
    sources += [cloud, root / 'app/src/test/java/io/legado/app/help/storage/CloudBackupOutcomeTest.kt']
with tempfile.TemporaryDirectory(prefix='backup-publication-') as tmp:
    subprocess.run(['java', '-cp', cp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect', '-classpath', cp, '-d', tmp, *map(str, sources)], check=True)
    classes = ['io.legado.app.help.storage.BackupPublicationFailureTest']
    if cloud.exists(): classes += ['io.legado.app.help.storage.CloudBackupOutcomeTest']
    subprocess.run(['java', '-cp', cp + os.pathsep + tmp, 'org.junit.runner.JUnitCore', *classes], check=True)
