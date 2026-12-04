@file:Suppress("RedundantVisibilityModifier", "unused", "UnusedReceiverParameter")
@file:JvmName("ReflectionFragmentViewBindings")

package io.legado.app.utils.viewbindingdelegate

import android.view.View
import androidx.annotation.IdRes
import androidx.fragment.app.Fragment
import androidx.lifecycle.LifecycleOwner
import androidx.viewbinding.ViewBinding

/** 通过 Fragment 的视图生命周期管理绑定；视图不存在时禁止访问。 */
private class FragmentViewBindingProperty<F : Fragment, T : ViewBinding>(
    viewBinder: (F) -> T
) : ViewBindingProperty<F, T>(viewBinder) {

    override fun getLifecycleOwner(thisRef: F): LifecycleOwner {
        if (thisRef.view == null) {
            throw IllegalStateException(
                "Can't access the Fragment View's LifecycleOwner when getView() is null. " +
                "This happens before onCreateView() or after onDestroyView(). " +
                "Make sure to only access the view binding when the fragment view is available."
            )
        }
        return thisRef.viewLifecycleOwner
    }
}

/**
 * 为 [Fragment] 创建以视图生命周期为边界的绑定属性委托。
 *
 * 仅在 Fragment 视图存在时访问；视图生命周期清理规则由 ViewBindingProperty 实现。
 * @param viewBinder 从当前 Fragment 获取或创建绑定的函数
 */
@JvmName("viewBindingFragment")
public fun <F : Fragment, T : ViewBinding> Fragment.viewBinding(viewBinder: (F) -> T): ViewBindingProperty<F, T> {
    return FragmentViewBindingProperty(viewBinder)
}

/**
 * 为 [Fragment] 现有视图创建绑定属性委托；不负责加载布局或创建 Fragment 视图。
 *
 * @param vbFactory 将视图绑定为 [ViewBinding] 的函数，例如 `MyViewBinding::bind`
 * @param viewProvider 获取待绑定视图的函数，默认调用 [Fragment.requireView]
 */
@JvmName("viewBindingFragment")
public inline fun <F : Fragment, T : ViewBinding> Fragment.viewBinding(
    crossinline vbFactory: (View) -> T,
    crossinline viewProvider: (F) -> View = Fragment::requireView
): ViewBindingProperty<F, T> {
    return viewBinding { fragment: F -> vbFactory(viewProvider(fragment)) }
}

/**
 * 为 [Fragment] 现有视图创建绑定属性委托；不负责加载布局或创建 Fragment 视图。
 *
 * @param vbFactory 将视图绑定为 [ViewBinding] 的函数，例如 `MyViewBinding::bind`
 * @param viewBindingRootId 在 Fragment.requireView() 中查找的绑定根视图 ID；必须存在
 */
@JvmName("viewBindingFragment")
public inline fun <T : ViewBinding> Fragment.viewBinding(
    crossinline vbFactory: (View) -> T,
    @IdRes viewBindingRootId: Int
): ViewBindingProperty<Fragment, T> {
    return viewBinding(vbFactory) { fragment: Fragment ->
        fragment.requireView().findViewById(viewBindingRootId)
    }
}