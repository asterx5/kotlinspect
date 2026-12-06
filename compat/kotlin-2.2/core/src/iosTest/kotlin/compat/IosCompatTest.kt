package compat

import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class IosCompatTest {
    @Test
    fun kotlinspectRecordsOnIos() = runTest { checkKotlinspect(expectEnabled = true) }
}
