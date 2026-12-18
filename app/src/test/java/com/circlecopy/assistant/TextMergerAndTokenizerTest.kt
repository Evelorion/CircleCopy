package com.circlecopy.assistant

import android.graphics.RectF
import com.circlecopy.assistant.model.BlockSource
import com.circlecopy.assistant.model.DetectedTextBlock
import com.circlecopy.assistant.model.ScreenTextDocument
import com.circlecopy.assistant.model.TextMergerAndTokenizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    @Test
    fun screenTextDocument_tapSelectsWordInsteadOfWholeParagraph() {
        val rect = RectF().apply {
            left = 0f
            top = 100f
            right = 500f
            bottom = 140f
        }
        val block = DetectedTextBlock(
            id = "b1",
            text = "快递单号 SF16892045 已发货",
            bounds = rect,
            source = BlockSource.OCR
        )
        val doc = ScreenTextDocument.build(listOf(block))
        val sCell = doc.chars.first { it.char == 'S' }
        val cx = (sCell.bounds.left + sCell.bounds.right) * 0.5f
        val cy = (sCell.bounds.top + sCell.bounds.bottom) * 0.5f
        val tapped = doc.findCharAtTap(cx, cy, 10f)
        assertNotNull(tapped)
        val selectedWord = doc.getSelectedText(tapped!!.wordStartIndex, tapped.wordEndIndex)
        assertEquals("SF16892045", selectedWord)
    }
}
