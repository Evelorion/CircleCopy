package com.circlecopy.assistant

import com.circlecopy.assistant.model.TextMergerAndTokenizer
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMergerAndTokenizerTest {

    @Test
    fun tokenizeSmart_extractsTrackingCodeAmountAndOtp() {
        val sample = "【顺丰速运】单号 SF1689204511837，取件码 938410，实付 ¥268.50"
        val tokens = TextMergerAndTokenizer.tokenizeSmart(sample)
        assertTrue(tokens.contains("SF1689204511837"))
        assertTrue(tokens.contains("938410"))
        assertTrue(tokens.contains("¥268.50"))
    }
}
