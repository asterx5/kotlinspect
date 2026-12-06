package compat

import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class WasmCompatTest {
    @Test
    fun kotlinspectIsANoOpOnWasm() = runTest { checkKotlinspect(expectEnabled = false) }
}
