package com.eterultimate.eteruee.phoneuse

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.eterultimate.eteruee.ai.core.Tool
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneUseToolTest {
    private val manager = PhoneUseManager()
    private val controller = FakeController(manager)
    private var selfInForeground = false
    private var floatingWindowOn = true
    private var checkedInSystem = false
    private var consent = true
    private val tool: Tool = buildPhoneUseTool(
        ownPackageName = "com.eterultimate.eteruee",
        manager = manager,
        authorize = { check(consent) { "User declined Phone Use" } },
        saveScreenshot = { "file:///screenshot.jpg" },
        isFloatingWindowOn = { floatingWindowOn },
        isCheckedInSystem = { checkedInSystem },
        isSelfInForeground = { selfInForeground },
    )

    private suspend fun call(build: JsonObjectBuilder.() -> Unit): String =
        tool.execute(buildJsonObject(build)).filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }

    @Test
    fun `without user approval no screen data is read and no gestures are sent`() = runTest {
        manager.attach(controller)
        consent = false
        listOf("observe", "screenshot", "tap", "list_apps").forEach { action ->
            val error = runCatching { call { put("action", action) } }.exceptionOrNull()
            assertEquals("User declined Phone Use", error?.message)
        }
        assertEquals(0, controller.captures)
        assertTrue(controller.gestures.isEmpty())
    }

    @Test
    fun `permission windows appearing while the overlay hides cancel a tap`() = runTest {
        manager.attach(controller)
        call { put("action", "observe") }
        launch {
            delay(60)
            controller.visible = listOf("com.android.permissioncontroller")
        }
        val error = runCatching { call { put("action", "tap"); put("element", 0) } }.exceptionOrNull()
        assertTrue(error!!.message!!.contains("blocked"))
        assertTrue(controller.gestures.isEmpty())
        assertFalse(manager.acting.value)
    }

    @Test
    fun `after revocation a pending action is refused`() = runTest {
        manager.attach(controller)
        launch {
            delay(60)
            floatingWindowOn = false
        }
        val error = runCatching { call { put("action", "press"); put("key", "home") } }.exceptionOrNull()
        assertTrue(error!!.message!!.contains("floating window"))
        assertTrue(controller.keys.isEmpty())
    }

    @Test
    fun `fails with guidance when the accessibility service is off`() = runTest {
        val error = runCatching { call { put("action", "observe") } }.exceptionOrNull()
        assertTrue(error!!.message!!.contains("not enabled"))
    }

    @Test
    fun `explains a service stopped by the system while still checked in settings`() = runTest {
        checkedInSystem = true
        val error = runCatching { call { put("action", "observe") } }.exceptionOrNull()
        assertTrue(error!!.message!!.contains("turn it off and on again"))
    }

    @Test
    fun `waits for a service that is still connecting`() = runTest {
        checkedInSystem = true
        launch {
            delay(500)
            manager.attach(controller)
        }
        assertTrue(call { put("action", "observe") }.isNotEmpty())
    }

    @Test
    fun `refuses to run while the floating window is off`() = runTest {
        manager.attach(controller)
        floatingWindowOn = false
        val error = runCatching {
            call {
                put("action", "press")
                put("key", "home")
            }
        }.exceptionOrNull()
        assertTrue(error!!.message!!.contains("floating window"))
        assertTrue(controller.keys.isEmpty())
    }

    @Test
    fun `observe lists elements on the grid`() = runTest {
        manager.attach(controller)
        val output = call { put("action", "observe") }
        assertTrue(output.contains("App: Demo (com.demo)"))
        // 中心 (540,1200) 在 1080x2400 的屏幕上是网格的 (500,500)
        assertTrue(output.contains("[0] Button \"Send\" clickable @(500,500)"))
        assertTrue(output.contains("[1] EditText \"Message\" editable focused @(250,900)"))
        // 没有文字的元素用资源 ID 说明用途，有文字的不带
        assertTrue(output.contains("[2] ImageView #btn_more clickable @(879,62)"))
        assertFalse(output.contains("ignored_when_labeled"))
    }

    @Test
    fun `tap on element hits its center in pixels while overlays yield`() = runTest {
        manager.attach(controller)
        call { put("action", "observe") }
        val output = call {
            put("action", "tap")
            put("element", 0)
        }
        assertEquals(listOf(540f, 1200f, 540f, 1200f), controller.gestures.single())
        assertEquals(listOf(true), controller.actingDuringGesture)
        assertFalse(manager.acting.value)
        // 结果直接带回操作后的界面
        assertTrue(output.startsWith("tap done."))
        assertTrue(output.contains("Elements"))
    }

    @Test
    fun `tap by grid coordinates converts to pixels`() = runTest {
        manager.attach(controller)
        // 模型有时把数字写成字符串
        call {
            put("action", "tap")
            put("x", "250")
            put("y", 750)
        }
        assertEquals(listOf(270f, 1800f, 270f, 1800f), controller.gestures.single())
    }

    @Test
    fun `scroll down moves the finger up`() = runTest {
        manager.attach(controller)
        call {
            put("action", "scroll")
            put("direction", "down")
        }
        val (fromX, fromY, toX, toY) = controller.gestures.single()
        assertEquals(fromX, toX)
        assertTrue(fromY > toY)
    }

    @Test
    fun `stale element index is rejected`() = runTest {
        manager.attach(controller)
        call { put("action", "observe") }
        val error = runCatching {
            call {
                put("action", "tap")
                put("element", 9)
            }
        }.exceptionOrNull()
        assertTrue(error!!.message!!.contains("Observe the screen again"))
        assertTrue(controller.gestures.isEmpty())
    }

    @Test
    fun `refuses to operate while this app is in the foreground except leaving it`() = runTest {
        manager.attach(controller)
        selfInForeground = true
        val error = runCatching {
            call {
                put("action", "tap")
                put("x", 1)
                put("y", 1)
            }
        }.exceptionOrNull()
        assertTrue(error!!.message!!.contains("foreground"))
        assertTrue(controller.gestures.isEmpty())

        call {
            put("action", "press")
            put("key", "home")
        }
        assertEquals(listOf(PhoneKey.HOME), controller.keys)
        call {
            put("action", "open_app")
            put("app", "demo")
        }
        assertEquals(listOf("com.demo"), controller.opened)
    }

    @Test
    fun `blocked apps cannot be listed or opened`() = runTest {
        manager.attach(controller)
        assertFalse(call { put("action", "list_apps") }.contains("Alipay"))
        val error = runCatching {
            call {
                put("action", "open_app")
                put("app", "Alipay")
            }
        }.exceptionOrNull()
        assertTrue(error!!.message!!.contains("blocked"))
        assertTrue(controller.opened.isEmpty())
    }

    @Test
    fun `inside a blocked app nothing is read or operated but leaving works`() = runTest {
        manager.attach(controller)
        call { put("action", "observe") }
        // 从别的应用跳转进了支付宝
        controller.visible = listOf("com.eg.android.AlipayGphone")
        listOf("observe", "screenshot", "tap").forEach { action ->
            val error = runCatching {
                call {
                    put("action", action)
                    put("element", 0)
                }
            }.exceptionOrNull()
            assertTrue(action, error!!.message!!.contains("blocked"))
        }
        assertTrue(controller.gestures.isEmpty())

        // 返回可以用，但结果里不带支付宝界面的内容
        val output = call {
            put("action", "press")
            put("key", "back")
        }
        assertEquals(listOf(PhoneKey.BACK), controller.keys)
        assertTrue(output.contains("blocked"))
        assertFalse(output.contains("Send"))
    }

    @Test
    fun `a blocked app that is visible but not on top still blocks everything`() = runTest {
        manager.attach(controller)
        // 分屏或下拉通知栏：最上层是别的应用，支付宝的界面还在屏幕上
        controller.visible = listOf("com.android.systemui", "com.eg.android.AlipayGphone")
        listOf("observe", "screenshot", "tap").forEach { action ->
            val error = runCatching {
                call {
                    put("action", action)
                    put("x", 500)
                    put("y", 500)
                }
            }.exceptionOrNull()
            assertTrue(action, error!!.message!!.contains("blocked"))
        }
        assertTrue(controller.gestures.isEmpty())

        // 操作之后才出现的也不把界面交给模型
        controller.visible = listOf("com.demo")
        controller.afterGesture = { controller.visible = listOf("com.demo", "com.eg.android.AlipayGphone") }
        val output = call {
            put("action", "tap")
            put("x", 500)
            put("y", 500)
        }
        assertTrue(output.contains("blocked"))
        assertFalse(output.contains("Send"))
    }

    @Test
    fun `type with submit sets text then presses enter`() = runTest {
        manager.attach(controller)
        call { put("action", "observe") }
        call {
            put("action", "type")
            put("element", 1)
            put("text", "hi")
            put("submit", true)
        }
        assertEquals(listOf(1 to "hi"), controller.texts)
        assertEquals(listOf(PhoneKey.ENTER), controller.keys)
    }

    @Test
    fun `submission is refused if a protected window opens after typing`() = runTest {
        manager.attach(controller)
        controller.afterTyping = { controller.visible = listOf("com.android.permissioncontroller") }
        val error = runCatching {
            call {
                put("action", "type")
                put("text", "hi")
                put("submit", true)
            }
        }.exceptionOrNull()
        assertTrue(error?.message?.contains("blocked") == true)
        assertEquals(listOf(null to "hi"), controller.texts)
        assertTrue(controller.keys.isEmpty())
    }

    @Test
    fun `action name is read from complete input only`() {
        assertEquals("tap", phoneUseActionOf("""{"action":"tap","element":3}"""))
        assertNull(phoneUseActionOf("""{"action":"ta"""))
        assertNull(phoneUseActionOf(""))
    }

    private class FakeController(private val manager: PhoneUseManager) : PhoneController {
        val gestures = mutableListOf<List<Float>>()
        var captures = 0
        val actingDuringGesture = mutableListOf<Boolean>()
        val keys = mutableListOf<PhoneKey>()
        val texts = mutableListOf<Pair<Int?, String>>()
        val opened = mutableListOf<String>()
        var afterGesture: () -> Unit = {}
        var afterTyping: () -> Unit = {}

        // 最上层的在前
        var visible = listOf("com.demo")

        override fun visiblePackages() = visible.toSet()

        override suspend fun captureScreen() = PhoneScreen(
            packageName = visible.first().also { captures++ },
            packages = visible.toSet(),
            appLabel = "Demo",
            width = 1080,
            height = 2400,
            keyboardVisible = false,
            elements = listOf(
                element(0, "Button", "Send", 440, 1100, 640, 1300, clickable = true),
                element(1, "EditText", "Message", 0, 2100, 540, 2220, editable = true, focused = true),
                element(2, "ImageView", "", 900, 100, 1000, 200, clickable = true, resourceId = "btn_more"),
            ),
            truncated = false,
        )

        override suspend fun screenshot(maxSide: Int) = ByteArray(0)

        override suspend fun gesture(fromX: Float, fromY: Float, toX: Float, toY: Float, durationMs: Long): Boolean {
            gestures += listOf(fromX, fromY, toX, toY)
            afterGesture()
            actingDuringGesture += manager.acting.value
            return true
        }

        override suspend fun setText(elementIndex: Int?, text: String): Boolean {
            texts += elementIndex to text
            afterTyping()
            return true
        }

        override suspend fun pressKey(key: PhoneKey): Boolean {
            keys += key
            return true
        }

        override fun listApps() = listOf(
            PhoneApp("com.demo", "Demo App"),
            PhoneApp("com.eg.android.AlipayGphone", "Alipay"),
        )

        override fun openApp(packageName: String): Boolean {
            opened += packageName
            return true
        }

        private fun element(
            index: Int,
            className: String,
            label: String,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            clickable: Boolean = false,
            editable: Boolean = false,
            focused: Boolean = false,
            resourceId: String? = "ignored_when_labeled",
        ) = PhoneElement(
            index, className, label, resourceId, left, top, right, bottom, clickable, editable, false, null, focused,
        )
    }
}
