package com.wangzan101.mika.cap

import com.wangzan101.mika.cap.phone.a11y.LazyPhoneScreen
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Method

/** 懒连手机屏幕的转发层要显式实现 [ScreenPort] 的每个成员(不能用默认实现漏掉一个)。 */
class LazyPortForwardingTest {
    @Test fun lazyPhoneScreenDeclaresEveryScreenPortMember() {
        assertOverrides(LazyPhoneScreen::class.java, ScreenPort::class.java)
    }

    private fun assertOverrides(implementation: Class<*>, vararg interfaces: Class<*>) {
        val declared = implementation.declaredMethods
            .filterNot { it.isSynthetic || it.isBridge }
            .map(::signature)
            .toSet()
        val required = interfaces
            .flatMap { it.declaredMethods.asList() }
            .filterNot { it.isSynthetic || it.isBridge }
            .map(::signature)
            .distinct()
        val missing = required.filterNot { it in declared }
        assertTrue(
            "${implementation.simpleName} is missing explicit members: ${missing.joinToString()}",
            missing.isEmpty(),
        )
    }

    private fun signature(method: Method): String =
        method.name + method.parameterTypes.joinToString(prefix = "(", postfix = ")") { it.name }
}
