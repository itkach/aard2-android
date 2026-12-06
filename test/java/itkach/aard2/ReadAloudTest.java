package itkach.aard2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class ReadAloudTest {

    @Test
    public void shortTextIsOnePiece() {
        assertEquals(Collections.singletonList("One. Two."),
                ReadAloud.split("One. Two.", Locale.ENGLISH, 100));
    }

    @Test
    public void longTextIsSplitBetweenSentences() {
        List<String> pieces = ReadAloud.split("One two. Three four. Five six.", Locale.ENGLISH, 21);
        assertEquals(Arrays.asList("One two. Three four. ", "Five six."), pieces);
    }

    @Test
    public void sentenceLongerThanTheLimitIsCut() {
        List<String> pieces = ReadAloud.split("abcdefghij klm. No.", Locale.ENGLISH, 6);
        assertEquals(Arrays.asList("abcdef", "ghij k", "lm. ", "No."), pieces);
        for (String piece : pieces) {
            assertTrue(piece.length() <= 6);
        }
    }

    @Test
    public void langsAreLanguageTagsOrNone() {
        assertEquals("en-US", ReadAloud.languageTag("en-US"));
        assertEquals("en-US", ReadAloud.languageTag("en_US"));
        assertEquals("uk", ReadAloud.languageTag("uk"));
        assertEquals("", ReadAloud.languageTag(""));
        assertEquals("", ReadAloud.languageTag("und"));
        assertEquals("", ReadAloud.languageTag("not a tag"));
    }
}
