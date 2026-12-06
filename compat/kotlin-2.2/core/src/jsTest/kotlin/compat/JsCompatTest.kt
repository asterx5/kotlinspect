package compat

import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class JsCompatTest {
    @Test
    fun kotlinspectIsANoOpOnJs() = runTest { checkKotlinspect(expectEnabled = false) }
}
