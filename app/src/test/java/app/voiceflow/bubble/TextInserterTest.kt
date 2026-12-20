package app.voiceflow.bubble

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextInserterTest {

    @Test fun blocksPasswordPinCardAndPhoneFields() {
        val text = InputType.TYPE_CLASS_TEXT
        assertTrue(TextInserter.isSensitiveInputType(text or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertTrue(TextInserter.isSensitiveInputType(text or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertTrue(TextInserter.isSensitiveInputType(text or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(TextInserter.isSensitiveInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        assertTrue(TextInserter.isSensitiveInputType(InputType.TYPE_CLASS_NUMBER))
        assertTrue(TextInserter.isSensitiveInputType(InputType.TYPE_CLASS_PHONE))
    }

    @Test fun allowsOrdinaryTextFields() {
        val text = InputType.TYPE_CLASS_TEXT
        assertFalse(TextInserter.isSensitiveInputType(text))
        assertFalse(TextInserter.isSensitiveInputType(text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertFalse(TextInserter.isSensitiveInputType(text or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
        assertFalse(TextInserter.isSensitiveInputType(text or InputType.TYPE_TEXT_VARIATION_URI))
        assertFalse(TextInserter.isSensitiveInputType(InputType.TYPE_NULL))
    }

    @Test fun addsSpacesAroundInsertedText() {
        assertEquals(" beta ", TextInserter.withSpacing("alphaomega", 5, 5, "beta"))
        assertEquals(" world", TextInserter.withSpacing("hello", 5, 5, "world"))
        assertEquals("hi", TextInserter.withSpacing("", 0, 0, "hi"))
        assertEquals("beta", TextInserter.withSpacing("alpha  omega", 6, 6, "beta"))
    }

    @Test fun noSpaceBeforePunctuation() {
        assertEquals(", too", TextInserter.withSpacing("me", 2, 2, ", too"))
        assertEquals(" now", TextInserter.withSpacing("go.", 3, 3, "now"))
        assertEquals("word", TextInserter.withSpacing(".", 0, 0, "word"))
    }
}
