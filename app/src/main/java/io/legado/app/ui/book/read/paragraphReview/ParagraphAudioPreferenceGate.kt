package io.legado.app.ui.book.read.paragraphReview

/**
 * 串行化首次偏好读取与用户本次开关操作，避免 IO 读回的旧值覆盖刚手动切换的选择。
 *
 * 读取前记录版本，用户每次切换递增版本；只有版本未变化时才允许在回到主线程后应用初读结果。
 * 仅在主线程访问；不持有 Context 或偏好对象，便于纯 JVM 测试。
 */
internal class ParagraphAudioPreferenceGate {
    private var selectionVersion = 0L

    fun snapshotVersion(): Long = selectionVersion

    fun markUserSelection() {
        selectionVersion++
    }

    fun canApplyInitial(readVersion: Long): Boolean = readVersion == selectionVersion
}
