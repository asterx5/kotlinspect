package compat

import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class DesktopCompatTest {
    @Test
    fun kotlinspectRecordsOnDesktop() = runTest { checkKotlinspect(expectEnabled = true) }
}
