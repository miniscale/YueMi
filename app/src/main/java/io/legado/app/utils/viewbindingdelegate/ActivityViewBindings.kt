@file:Suppress("RedundantVisibilityModifier", "unused")

package io.legado.app.utils.viewbindingdelegate

import android.view.LayoutInflater
import androidx.core.app.ComponentActivity
import androidx.viewbinding.ViewBinding

/**
 * 为 [ComponentActivity] 创建同步懒加载的 [ViewBinding]。
 *
 * 首次读取属性时调用 [bindingInflater]，后续复用同一实例。
 * @param bindingInflater 使用 Activity 的 LayoutInflater 创建绑定的函数
 * @param setContentView 是否在首次创建时将 binding.root 设为 Activity 内容视图，默认不设置
 */
@JvmName("viewBindingActivity")
inline fun <T : ViewBinding> ComponentActivity.viewBinding(
    crossinline bindingInflater: (LayoutInflater) -> T,
    setContentView: Boolean = false
) = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
    val binding = bindingInflater.invoke(layoutInflater)
    if (setContentView) {
        setContentView(binding.root)
    }
    binding
}
