package com.script.rhino

import org.htmlunit.corejs.javascript.Context
import org.htmlunit.corejs.javascript.ScriptableObject
import org.htmlunit.corejs.javascript.Wrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** 每次运行都重新定义引擎类，即使其他测试已经初始化过 Rhino。 */
class RhinoColdStartTest {
    @Test
    fun coldInitializationBlocksConcurrentEntry() {
        val contextInitializing = CountDownLatch(1)
        val continueInitialization = CountDownLatch(1)
        val loader = ColdRhinoLoader(javaClass.classLoader, contextInitializing, continueInitialization)
        val startup = coldCall(loader, "initializeEngine")
        val concurrentStarted = CountDownLatch(1)
        val concurrent = FutureTask {
            concurrentStarted.countDown()
            invokeScenario(loader, "initializeNativeJavaObject")
        }
        val startupThread = daemon("rhino-cold-start", startup)
        val concurrentThread = daemon("rhino-concurrent-entry", concurrent)

        try {
            startupThread.start()
            val reached = contextInitializing.await(5, TimeUnit.SECONDS)
            // 单独抛出链接等错误，避免与预热未发生的断言失败混淆。
            if (!reached && startup.isDone) startup.get()
            assertTrue("initialize() must initialize Context before returning", reached)
            assertFalse("Startup escaped while Context was still initializing", startup.isDone)
            concurrentThread.start()
            assertTrue(concurrentStarted.await(5, TimeUnit.SECONDS))
            concurrentThread.join(200)
            assertFalse("Concurrent engine access escaped the initialization barrier", concurrent.isDone)
        } finally {
            continueInitialization.countDown()
        }
        // 停止或中断线程都无法解除 JVM 类初始化死锁；使用守护线程
        // 配合有时限的等待，避免回归问题使 Gradle 测试工作进程挂起。
        startup.get(10, TimeUnit.SECONDS)
        concurrent.get(10, TimeUnit.SECONDS)
    }

    @Test
    fun coldInitializationDoesNotBindContextAndKeepsFactoryBehavior() {
        val loader = ColdRhinoLoader(javaClass.classLoader, CountDownLatch(0), CountDownLatch(0))
        val scenario = coldCall(loader, "initializeAndCheckFactory")
        daemon("rhino-cold-start-behavior", scenario).start()
        scenario.get(10, TimeUnit.SECONDS)
    }

    private fun coldCall(loader: ClassLoader, method: String) = FutureTask {
        invokeScenario(loader, method)
    }

    private fun invokeScenario(loader: ClassLoader, method: String) {
        Class.forName("com.script.rhino.RhinoColdStartScenario", true, loader)
            .getMethod(method).invoke(null)
    }

    private fun daemon(name: String, task: Runnable) = Thread(task, name).apply { isDaemon = true }

    /**
     * 在 Context 真正执行初始化时设置屏障，而非在校验器提前加载该类型时设置。
     * Rhino 的 Context 初始化器会读取 ScriptRuntime.emptyArgs；阻塞该解析过程
     * 即可观测到初始化尚未完成，无需修改依赖的字节码。
     */
    private class ColdRhinoLoader(
        parent: ClassLoader,
        private val contextInitializing: CountDownLatch,
        private val continueInitialization: CountDownLatch,
    ) : ClassLoader(parent) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (!name.startsWith("com.script.") &&
                !name.startsWith("org.htmlunit.corejs.javascript.")
            ) {
                return super.loadClass(name, resolve)
            }
            // 等待时不要持有类加载器的监视器锁，避免在测试线程之间
            // 人为引入无关的类加载器循环锁依赖。
            if (name == "org.htmlunit.corejs.javascript.ScriptRuntime" &&
                Thread.currentThread().stackTrace.any {
                    it.className == "org.htmlunit.corejs.javascript.Context" &&
                        it.methodName == "<clinit>"
                }
            ) {
                contextInitializing.countDown()
                check(continueInitialization.await(20, TimeUnit.SECONDS)) {
                    "Test did not release Context initialization"
                }
            }
            synchronized(this) {
                val type = findLoadedClass(name) ?: run {
                    val resource = name.replace('.', '/') + ".class"
                    val bytes = (parent.getResourceAsStream(resource)
                        ?: throw ClassNotFoundException(name)).use { it.readBytes() }
                    defineClass(name, bytes, 0, bytes.size)
                }
                if (resolve) resolveClass(type)
                return type
            }
        }
    }
}

/** 在隔离的类加载器内运行，使用实际生产 API，而非模拟的 Rhino 类型。 */
object RhinoColdStartScenario {
    @JvmStatic
    fun initializeEngine() {
        RhinoScriptEngine.initialize()
    }

    @JvmStatic
    fun initializeAndCheckFactory() {
        RhinoScriptEngine.initialize()
        assertNull("Initialization must not enter a Context on its caller", Context.getCurrentContext())
        val cx = Context.enter()
        try {
            assertTrue("Global factory must still create RhinoContext", cx is RhinoContext)
            assertEquals(Context.VERSION_ES6, cx.languageVersion)
            assertTrue(cx.isInterpretedMode)
            assertSame(RhinoWrapFactory, cx.wrapFactory)
            assertSame(RhinoDebugAdapter, cx.debugger)
            assertSame(
                RhinoClassShutter,
                Context::class.java.getDeclaredMethod("getClassShutter")
                    .apply { isAccessible = true }.invoke(cx),
            )
            assertEquals(10000, cx.instructionObserverThreshold)
            assertEquals(1000, cx.maximumInterpreterStackDepth)
            assertTrue(cx.hasFeature(Context.FEATURE_E4X))
            assertTrue(cx.hasFeature(Context.FEATURE_ENABLE_JAVA_MAP_ACCESS))
            assertTrue(cx.hasFeature(Context.FEATURE_LEGADO_DYNAMIC_DEFAULT_THIS))
            assertTrue(cx.hasFeature(Context.FEATURE_LEGADO_DYNAMIC_EVAL_REALM))

            val scope = RhinoScriptEngine.newStandardTopLevel()
            assertEquals(42.0, (RhinoScriptEngine.eval("6 * 7", scope) as Number).toDouble(), 0.0)
            val host = hashMapOf("marker" to "wrapped")
            val wrapped = Context.javaToJS(host, scope)
            assertTrue(wrapped is CatchableNativeJavaMap)
            assertSame(host, (wrapped as Wrapper).unwrap())
            ScriptableObject.putProperty(scope, "host", wrapped)
            assertEquals("wrapped", RhinoScriptEngine.eval("host.get('marker')", scope))
            assertFalse("Evaluation must restore the execution gate", (cx as RhinoContext).allowScriptRun)
        } finally {
            Context.exit()
        }
        assertNull("Evaluation must balance Context entry/exit", Context.getCurrentContext())
    }

    @JvmStatic
    fun initializeNativeJavaObject() {
        RhinoScriptEngine.initialize()
        assertNull("Concurrent initialization must not enter a Context", Context.getCurrentContext())
        Class.forName(
            "org.htmlunit.corejs.javascript.NativeJavaObject",
            true,
            RhinoColdStartScenario::class.java.classLoader,
        )
        assertNull(Context.getCurrentContext())
    }
}
