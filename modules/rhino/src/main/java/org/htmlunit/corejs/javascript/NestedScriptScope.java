package org.htmlunit.corejs.javascript;

import org.htmlunit.corejs.javascript.xml.XMLLib;

/**
 * 将宿主发起的嵌套求值隔离在其自身的领域中。否则 Rhino 会保留
 * 最外层的顶层调用，包括动态默认 this/eval 所使用的领域。
 * 通过同包访问引擎内部状态可避免反射。RhinoClassShutter 明确
 * 禁止脚本访问此类；只有宿主的 eval 入口会调用它。
 */
public final class NestedScriptScope implements AutoCloseable {
    private final Context context;
    private final TopLevel previousScope;
    private final XMLLib previousXmlLib;

    private NestedScriptScope(Context context, TopLevel scope) {
        this.context = context;
        previousScope = context.topCallScope;
        previousXmlLib = context.cachedXMLLib;
        context.topCallScope = scope;
        context.cachedXMLLib = null;
    }

    public static NestedScriptScope enter(Context context, VarScope scope) {
        TopLevel topLevel = ScriptableObject.getTopLevelScope(scope);
        // 根求值仍必须通过 Rhino 常规的 doTopCall 入口进入。
        if (context.topCallScope == null || context.topCallScope == topLevel) {
            return null;
        }
        return new NestedScriptScope(context, topLevel);
    }

    @Override
    public void close() {
        context.topCallScope = previousScope;
        context.cachedXMLLib = previousXmlLib;
    }
}
